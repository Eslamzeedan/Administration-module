"""Optional department dispatch restrictions. Existing sites retain the default rules."""
import frappe


CLOSED = {}  # Restrict to the requesting department and allow no vehicle.


def policy(doc):
    routes = configured()
    if not routes:
        return None
    if not isinstance(routes, dict):
        return CLOSED
    if doc.department in routes:
        rule = routes[doc.department]
        return rule if isinstance(rule, dict) else CLOSED
    # A renamed or misspelled key would silently lift its department's limits.
    # Until it is corrected, no unlisted department is treated as unrestricted.
    return CLOSED if unknown_departments() else None


def configured():
    return (getattr(frappe, "conf", None) or {}).get("adm_department_routes")


def unknown_departments():
    routes = configured()
    if not isinstance(routes, dict):
        return []
    return [name for name in routes if not frappe.db.exists("Department", name)]


def require_department(doc):
    """New requests on a routed site must be attributable to a department."""
    if configured() and not doc.department:
        frappe.throw("Department routing needs a requester with an active Employee department in the same company")


def may_manage(doc, is_admin):
    """A manager may cancel or operate on a request they own or are in scope for."""
    return bool(is_admin() and (doc.requested_by == frappe.session.user or in_scope(doc)))


def in_scope(doc, user=None):
    if policy(doc) is None:
        return True
    user = user or frappe.session.user
    if not user or user == doc.requested_by:
        return False
    if department_employee(doc, user):
        return True
    # A central fleet, store or runner pool may serve this department when the
    # site names its accounts. This never grants approval authority.
    return user in shared_staff(policy(doc)) and bool(frappe.db.exists("Employee", {
        "user_id": user, "company": doc.company, "status": "Active"}))


def shared_staff(rule):
    names = rule.get("shared_staff") if isinstance(rule, dict) else None
    return names if isinstance(names, list) else []


def department_employee(doc, user):
    return bool(frappe.db.exists("Employee", {
        "user_id": user, "company": doc.company,
        "department": doc.department, "status": "Active",
    }))


def has_approver(doc, role, excluded=()):
    """Is anyone in the requesting department able to decide this request?"""
    blocked = {doc.requested_by, *excluded}
    for user in frappe.get_all("Employee", filters={"company": doc.company, "department": doc.department,
            "status": "Active", "user_id": ["is", "set"]}, pluck="user_id"):
        if user not in blocked and role in frappe.get_roles(user) and frappe.db.get_value("User", user, "enabled"):
            return True
    return False


def can_approve(doc, user, role, is_admin, excluded=()):
    """Department approver first. A manager decides only when nobody there can."""
    user = user or frappe.session.user
    if not user or user in {doc.requested_by, *excluded}:
        return False
    if role in frappe.get_roles(user) and department_employee(doc, user):
        return True
    return bool(is_admin(user) and not has_approver(doc, role, excluded))


def require_scope(doc, user=None):
    if not in_scope(doc, user):
        message = "Action requires a different employee in the requesting department"
        unknown = unknown_departments()
        if unknown:
            message += ". adm_department_routes names unknown departments: " + ", ".join(unknown)
        frappe.throw(message, frappe.PermissionError)


def fleet_match(doc, vehicle=None, driver=None):
    rule = policy(doc)
    if rule is None:
        return True
    vehicles = rule.get("vehicles")
    if vehicle is not None and (not isinstance(vehicles, list) or vehicle not in vehicles):
        return False
    if driver is not None:
        user = frappe.db.get_value("ADM Driver", {"name": driver, "enabled": 1}, "user")
        return bool(user and in_scope(doc, user))
    return True
