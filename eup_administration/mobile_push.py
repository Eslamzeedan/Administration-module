"""Send a private, content-free mobile signal after a notice commits."""
from datetime import timedelta
import hashlib
from importlib.util import find_spec
import re

import frappe
from frappe.utils import add_days, now_datetime


DOCTYPE = "ADM Push Device"
TOKEN = re.compile(r"[A-Za-z0-9:_-]{20,2048}")
BINDING = re.compile(r"[0-9a-f]{32}")


MISSING_LIBRARY = "Firebase push is configured but firebase-admin is not installed"


def enabled():
    return bool(frappe.conf.get("adm_fcm_project_id"))


def ready():
    """Push is configured and can be sent. In-app notices never depend on this."""
    if not enabled():
        return False
    if find_spec("firebase_admin"):
        return True
    # One visible entry a day, instead of a failed background job for every notice.
    if frappe.cache.set(frappe.cache.make_key("eup_push_library_missing"), 1, ex=86400, nx=True):
        frappe.log_error(title=MISSING_LIBRARY, defer_insert=True, message=(
            "Notices still appear inside the app. To enable push, run in the bench folder: "
            "./env/bin/pip install 'firebase-admin>=7,<8', then: bench restart"))
    return False


def check_setup():
    """For the administrator: bench --site SITE execute eup_administration.mobile_push.check_setup"""
    if not enabled():
        return "Firebase push is off: adm_fcm_project_id is not set"
    if not find_spec("firebase_admin"):
        return MISSING_LIBRARY
    import google.auth
    try:
        google.auth.default(scopes=["https://www.googleapis.com/auth/firebase.messaging"])
    except Exception as error:
        return f"Firebase server credentials cannot be loaded ({type(error).__name__})"
    return "Ready. Workers need the same credentials in their own environment"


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

    # Import only on a configured worker. Credentials use Google ADC.
    import firebase_admin
    from firebase_admin import messaging

    project = str(frappe.conf.adm_fcm_project_id)
    app_name = "eup-fcm-" + project
    try:
        app = firebase_admin.get_app(app_name)
    except ValueError:
        app = firebase_admin.initialize_app(options={"projectId": project}, name=app_name)
    errors = 0
    for device in devices:
        try:
            messaging.send(
                messaging.Message(
                    token=device.registration_token,
                    data={"kind": "administration_notice", "binding": device.binding},
                    android=messaging.AndroidConfig(priority="high", ttl=timedelta(minutes=5)),
                ),
                app=app,
            )
        except messaging.UnregisteredError:
            frappe.db.delete(DOCTYPE, {"name": device.name, "binding": device.binding})
        except Exception:
            # Provider errors can contain registration tokens. Keep logs generic.
            errors += 1
    if errors:
        frappe.logger("eup_mobile_push").warning("FCM delivery failed for %s device(s)", errors)
