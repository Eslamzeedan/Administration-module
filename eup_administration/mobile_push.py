"""Send a private, content-free mobile signal after a notice commits."""
import hashlib
import re

import frappe
from frappe.utils import add_days, now_datetime


DOCTYPE = "ADM Push Device"
TOKEN = re.compile(r"[A-Za-z0-9:_-]{20,2048}")
BINDING = re.compile(r"[0-9a-f]{32}")


SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
ENDPOINT = "https://fcm.googleapis.com/v1/projects/{0}/messages:send"
CREDENTIALS_FAILED = "Firebase push is configured but its server credentials do not work"


def ready():
    """Push is configured. In-app notices never depend on this."""
    return bool(frappe.conf.get("adm_fcm_project_id"))


def _session():
    """An authorized HTTPS session. Uses the libraries Frappe already installs.

    The site setting adm_fcm_credentials names the service account key on this server;
    without it, Google's application default credentials apply.
    """
    from google.auth.transport.requests import AuthorizedSession, Request

    path = frappe.conf.get("adm_fcm_credentials")
    if path:
        from google.oauth2.service_account import Credentials
        credentials = Credentials.from_service_account_file(path, scopes=[SCOPE])
        if credentials.project_id != frappe.conf.get("adm_fcm_project_id"):
            raise ValueError("The key belongs to another Firebase project")
    else:
        import google.auth
        credentials = google.auth.default(scopes=[SCOPE])[0]
    credentials.refresh(Request())
    return AuthorizedSession(credentials)


def check_setup():
    """For the administrator: bench --site SITE execute eup_administration.mobile_push.check_setup"""
    if not ready():
        return "Firebase push is off: adm_fcm_project_id is not set"
    try:
        _session().close()
    except Exception as error:
        # The type is enough to act on; the text could quote the key.
        return f"{CREDENTIALS_FAILED} ({type(error).__name__})"
    phones = frappe.db.count(DOCTYPE, {"valid_until": [">", now_datetime()]})
    return f"Ready. Google accepted the server key. Registered phones: {phones}"


def _valid_binding(binding):
    if not isinstance(binding, str) or not BINDING.fullmatch(binding):
        frappe.throw("Invalid mobile binding", frappe.ValidationError)


@frappe.whitelist(methods=["POST"])
def register(token, binding):
    """Bind the installation to the authenticated user, never a supplied user ID."""
    if not ready():
        return {"enabled": False}
    _valid_binding(binding)
    if not isinstance(token, str) or not TOKEN.fullmatch(token):
        frappe.throw("Invalid device token", frappe.ValidationError)
    user = frappe.session.user
    if user == "Guest" or not frappe.db.get_value("User", user, "enabled"):
        frappe.throw("Active account required", frappe.PermissionError)
    name = hashlib.sha256(token.encode()).hexdigest()
    values = {
        "account": user, "registration_token": token, "binding": binding,
        "valid_until": add_days(now_datetime(), 30),
    }
    frappe.get_doc({"doctype": DOCTYPE, "name": name, **values}).db_insert(ignore_if_duplicate=True)
    frappe.db.set_value(DOCTYPE, name, values)
    return {"enabled": True}


@frappe.whitelist(methods=["POST"])
def unregister(binding):
    _valid_binding(binding)
    frappe.db.delete(DOCTYPE, {"account": frappe.session.user, "binding": binding})


def queue_notice(doc, method=None):
    if doc.app != "eup_administration" or not doc.for_user or not ready():
        return
    frappe.enqueue("eup_administration.mobile_push.send_notice", notice=doc.name, queue=frappe.conf.get("adm_fcm_queue", "default"), enqueue_after_commit=True)


def send_notice(notice):
    if not ready():
        return
    row = frappe.db.get_value("Notification Log", notice, ["app", "for_user", "read"], as_dict=True)
    if not row or row.app != "eup_administration" or row.read:
        return
    if not frappe.db.get_value("User", row.for_user, "enabled"):
        return
    devices = frappe.get_all(
        DOCTYPE, filters={"account": row.for_user, "valid_until": [">", now_datetime()]},
        fields=["name", "registration_token", "binding"], limit_page_length=0,
    )
    if not devices:
        return

    try:
        session = _session()
    except Exception as error:
        # One visible entry a day, instead of a failed background job for every notice.
        if frappe.cache.set(frappe.cache.make_key("eup_push_credentials_failed"), 1, ex=86400, nx=True):
            frappe.log_error(title=CREDENTIALS_FAILED, message=(
                f"{type(error).__name__}. Notices still appear inside the app. To see the current state run: "
                "bench --site SITE execute eup_administration.mobile_push.check_setup"))
        return
    url, errors = ENDPOINT.format(frappe.conf.adm_fcm_project_id), 0
    with session:
        for device in devices:
            try:
                reply = session.post(url, timeout=10, json={"message": {
                    "token": device.registration_token,
                    "data": {"kind": "administration_notice", "binding": device.binding},
                    "android": {"priority": "HIGH", "ttl": "300s"},
                }})
                if reply.status_code == 200:
                    continue
                if _unregistered(reply):
                    frappe.db.delete(DOCTYPE, {"name": device.name, "binding": device.binding})
                    continue
            except Exception:
                pass  # Provider errors can contain registration tokens. Keep logs generic.
            errors += 1
    if errors:
        frappe.logger("eup_mobile_push").warning("FCM delivery failed for %s device(s)", errors)


def _unregistered(reply):
    """The app was removed from that phone, or Firebase replaced its token."""
    if reply.status_code != 404:
        return False
    details = (reply.json().get("error") or {}).get("details") or []
    return any(isinstance(row, dict) and row.get("errorCode") == "UNREGISTERED" for row in details)
