"""Send a private, content-free mobile signal after a notice commits."""
from datetime import timedelta
import hashlib
import re

import frappe
from frappe.utils import add_days, now_datetime


DOCTYPE = "ADM Push Device"
TOKEN = re.compile(r"[A-Za-z0-9:_-]{20,2048}")
BINDING = re.compile(r"[0-9a-f]{32}")


def enabled():
    return bool(frappe.conf.get("adm_fcm_project_id"))


def _valid_binding(binding):
    if not isinstance(binding, str) or not BINDING.fullmatch(binding):
        frappe.throw("Invalid mobile binding", frappe.ValidationError)


@frappe.whitelist(methods=["POST"])
def register(token, binding):
    """Bind the installation to the authenticated user, never a supplied user ID."""
    if not enabled():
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
    if not enabled() or doc.app != "eup_administration" or not doc.for_user:
        return
    frappe.enqueue("eup_administration.mobile_push.send_notice", notice=doc.name, queue=frappe.conf.get("adm_fcm_queue", "default"), enqueue_after_commit=True)


def send_notice(notice):
    if not enabled():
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
