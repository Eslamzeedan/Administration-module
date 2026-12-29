"""In-app notices for trips, supplies, general services and V4 operations.

Notices follow the saved state change, so phone, web and Desk notify the same people.
Runner errands have their own notices in mobile_errands. The app translates these titles.
"""
import frappe
from eup_administration.mobile_push import queue_notice

MANAGER = "Administration Manager"
STOREKEEPER = "Administration Storekeeper"
SYSTEM = "System Manager"


def members(role):
    candidates = frappe.get_all("Has Role", filters={"role": role, "parenttype": "User"}, pluck="parent")
    if not candidates:
        return []
    return frappe.get_all("User", filters={"name": ["in", candidates], "enabled": 1}, pluck="name")


def notify(doc, users, title):
    actor = frappe.session.user
    for user in sorted(set(users) - {None, "", actor}):
        if not frappe.db.get_value("User", user, "enabled") or not doc.has_permission("read", user=user):
            continue
        send(user, title, doc.doctype, doc.name)


def send(user, title, doctype, name, link=None):
    """One in-app notice. Callers have checked that the user may read the document."""
    # db_insert keeps this channel in-app: Notification Log.after_insert may send mail.
    notice = frappe.get_doc(dict(doctype="Notification Log", for_user=user, from_user=frappe.session.user, type="Alert",
        app="eup_administration", document_type=doctype, document_name=name, title=title, subject=title, link=link))
    notice.db_insert()
    queue_notice(notice)
    frappe.publish_realtime("notification", user=user, after_commit=True)


def changed(doc):
    before = doc.get_doc_before_save()
    return bool(before and before.status != doc.status)


def trip(doc, method=None):
    if not changed(doc):
        return
    from eup_administration import department_routing as route
    if doc.status == "Requested":
        people = [u for u in members(MANAGER) or members(SYSTEM) if u != doc.requested_by and route.in_scope(doc, u)]
        notify(doc, people, "Car request awaiting approval")
    elif doc.status == "Assigned":
        notify(doc, [driver_user(doc)], "A trip was assigned to you")
        notify(doc, {doc.requested_by} - {driver_user(doc)}, "Car request approved")
    elif doc.status == "Rejected":
        notify(doc, [doc.requested_by], "Car request rejected")
    elif doc.status == "Cancelled":
        notify(doc, [doc.requested_by, driver_user(doc)], "Car request cancelled")


def driver_user(doc):
    return frappe.db.get_value("ADM Driver", doc.driver, "user") if doc.driver else None


def supply(doc, method=None):
    if not changed(doc):
        return
    from eup_administration import consumables
    from eup_administration import department_routing as route
    if doc.status == "Pending Approval":
        people = [u for u in members(consumables.APPROVER) if consumables.department_approver(doc, u)]
        if not people or not route.has_approver(doc, consumables.APPROVER):
            people += [u for u in members(MANAGER) or members(SYSTEM) if consumables.department_approver(doc, u)]
        notify(doc, people, "Supply request awaiting approval")
    elif doc.status == "Approved":
        keepers = [u for u in members(STOREKEEPER) if route.in_scope(doc, u)]
        notify(doc, set(keepers) - {doc.requested_by}, "Supply request awaiting issue")
        notify(doc, [doc.requested_by], "Supply request approved")
    elif doc.status == "Rejected":
        notify(doc, [doc.requested_by], "Supply request rejected")
    elif doc.status == "Fulfilled":
        notify(doc, [doc.requested_by], "Supplies issued")


def step_approvers(step, case, authorized):
    """Everyone the approval engine itself would accept for this step."""
    people = set(members(step.approver_role))
    if step.allow_delegation:
        people |= set(frappe.get_all("ADM Approval Delegation",
            filters={"company": case.company, "enabled": 1}, pluck="delegate"))
    return [user for user in people if authorized(step, case, user)[0]]


def general(doc, method=None):
    if not changed(doc):
        return
    if doc.status == "Pending Approval":
        general_step(doc)
    elif doc.status == "Approved":
        notify(doc, set(members(MANAGER) or members(SYSTEM)) - {doc.requested_by}, "Service request awaiting assignment")
        notify(doc, [doc.requested_by], "Service request approved")
    elif doc.status == "Rejected":
        notify(doc, [doc.requested_by], "Service request rejected")
    elif doc.status == "Assigned":
        notify(doc, [doc.assigned_to], "A service request was assigned to you")
    elif doc.status == "Completed":
        notify(doc, [doc.requested_by], "Service request completed")


def general_step(doc):
    from eup_administration.v3.approval import _authorized
    name = frappe.db.get_value("ADM Approval Case", {"reference_doctype": doc.doctype,
        "reference_name": doc.name, "status": "Pending"}, "name")
    if not name:
        return
    case = frappe.get_doc("ADM Approval Case", name)
    policy = frappe.get_doc("ADM Approval Policy", case.policy)
    step = next((s for s in policy.steps if int(s.step_number) == int(case.current_step)), None)
    if step:
        notify(doc, step_approvers(step, case, _authorized), "Service request awaiting approval")


def operation_step(doc, run, policy):
    from eup_administration.v4.workflow import _authorized, _case
    step = next((s for s in policy.approval_bands if s.transition_action == run.pending_action
                 and s.step_number == run.approval_step), None)
    if step:
        notify(doc, step_approvers(step, _case(doc), _authorized), "Service request awaiting approval")
