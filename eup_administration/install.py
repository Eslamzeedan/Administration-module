import json
import frappe

ROLES = ('Administration Manager', 'Administration User', 'Administration Driver',
         'Administration Requester', 'Administration Runner', 'Administration Department Approver', 'Administration Storekeeper',
         'Administration Coordinator', 'Administration Auditor')

def ensure_roles():
    for role in ROLES:
        if not frappe.db.exists('Role', role):
            frappe.get_doc({'doctype': 'Role', 'role_name': role, 'desk_access': 1}).insert(ignore_permissions=True)


ALERT_SETTINGS = {'enable_expiry_alerts': 1, 'expiry_alert_days': 30, 'enable_daily_digest': 1, 'alert_hour': 8}


def ensure_alert_settings():
    """A single DocType never stores defaults for fields added later, so an update sets them once."""
    stored = {row[0] for row in frappe.db.sql("SELECT field FROM `tabSingles` WHERE doctype='ADM Settings'")}
    for field, value in ALERT_SETTINGS.items():
        if field not in stored:
            frappe.db.set_single_value('ADM Settings', field, value, update_modified=False)


def setup():
    ensure_roles()
    ensure_alert_settings()
    from eup_administration.workspaces import ensure_workspaces
    from eup_administration.navigation import configure, refresh_standard_icons
    ensure_workspaces()
    configure()
    refresh_standard_icons()
    frappe.clear_cache()
