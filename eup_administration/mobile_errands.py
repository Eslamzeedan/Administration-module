"""Approval inbox and transactional in-app notices for runner requests."""
from contextlib import contextmanager
from contextvars import ContextVar

import frappe
from eup_administration.mobile_push import queue_notice
from eup_administration import department_routing as route
from frappe.utils import add_days, cint, get_datetime, getdate, now_datetime
from eup_administration import errand_areas, runner, submissions
from eup_administration.handoffs import members

DOCTYPE = "ADM Service Request"
AWAITING_DISPATCH = "مشوار مندوب بانتظار الإسناد"
AWAITING_VERIFICATION = "اكتمل مشوار المندوب وينتظر التحقق"
COMPLETED = "اكتمل مشوار المندوب"
CLOSED = "تم إغلاق مشوار المندوب"
HANDED_OVER = "تم نقل المشوار إلى مندوب آخر"
CANCELLED = "تم إلغاء مشوار المندوب"

_dispatching = ContextVar("adm_errand_dispatching", default=False)


@contextmanager
def dispatching():
    token = _dispatching.set(True)
    try:
        yield
    finally:
        _dispatching.reset(token)


def actionable(doc, user):
    return (user not in {doc.requested_by, doc.assigned_runner}
            and runner.approver_for(doc, user)
            and frappe.has_permission(DOCTYPE, "read", doc=doc, user=user))


def approvers(doc):
    """Department approvers, or managers when the department has none."""
    found = {u for u in members(runner.APPROVER_ROLE) if actionable(doc, u)}
    if found and route.has_approver(doc, runner.APPROVER_ROLE, {doc.assigned_runner}):
        return found
    # An administrator who also holds the approver role must not hide the request
    # from the managers who cover a department without its own approver.
    found |= {u for u in members("Administration Manager") if actionable(doc, u)}
    return found or {u for u in members("System Manager") if actionable(doc, u)}


def dispatchers(doc):
    for role in ("Administration Manager", "System Manager"):
        found = {u for u in members(role) if route.in_scope(doc, u)}
        if found:
            return found
    return set()


def can_verify(doc, user):
    # Managers see a completed errand in their queue only when no department
    # approver can verify it; they keep the authority to close any errand.
    return actionable(doc, user) and (
        runner.APPROVER_ROLE in runner.roles(user)
        or not route.has_approver(doc, runner.APPROVER_ROLE, {doc.assigned_runner}))


def notify_transition(doc):
    before = doc.get_doc_before_save()
    if not before or (doc.status == before.status and doc.assigned_runner == before.assigned_runner):
        return
    actor = frappe.session.user
    notices = {}  # One notice per person; an action request replaces a plain update.
    if doc.status == "Pending Approval":
        notices = dict.fromkeys(approvers(doc), "مشوار مندوب بانتظار موافقتك")
    elif doc.status == "Approved":
        notices = {doc.requested_by: "تمت الموافقة على مشوار المندوب"}
        if not _dispatching.get():
            notices.update(dict.fromkeys(dispatchers(doc) - {actor}, AWAITING_DISPATCH))
    elif doc.status == "Rejected":
        notices = {doc.requested_by: "تم رفض مشوار المندوب"}
    elif doc.status == "Assigned" and doc.assigned_runner:
        notices = {doc.assigned_runner: "تم إسناد مشوار مندوب إليك"}
        if before.assigned_runner and before.assigned_runner != doc.assigned_runner:
            notices[before.assigned_runner] = HANDED_OVER
    elif doc.status == "Completed":
        notices = {doc.requested_by: COMPLETED}
        notices.update(dict.fromkeys(approvers(doc), AWAITING_VERIFICATION))
    elif doc.status == "Closed":
        notices = dict.fromkeys({doc.requested_by} - {actor}, CLOSED)
    elif doc.status == "Cancelled":
        notices = dict.fromkeys({doc.requested_by, doc.assigned_runner} - {None, "", actor}, CANCELLED)
    for user, title in sorted(notices.items()):
        # Store a mobile/in-app notice in the same transaction as the decision.
        # Notification Log.after_insert may send mail; this channel is in-app only.
        notice = frappe.get_doc(dict(doctype="Notification Log", for_user=user,
            from_user=actor, type="Alert", app="eup_administration",
            document_type=DOCTYPE, document_name=doc.name, title=title, subject=title))
        notice.db_insert()
        queue_notice(notice)
        frappe.publish_realtime("notification", user=user, after_commit=True)


CREATE_FIELDS = {"request_type", "purpose", "service_location", "service_area", "priority", "needed_by"}


@frappe.whitelist(methods=["POST"])
def create(values, request_id=None):
    """Create and submit together, so a lost response cannot leave a stray draft."""
    values = frappe.parse_json(values) if isinstance(values, str) else values
    if not isinstance(values, dict) or not set(values) <= CREATE_FIELDS:
        frappe.throw("Unsupported errand request fields")

    def save(token):
        doc = frappe.get_doc({"doctype": DOCTYPE, **values, "client_request_id": token}).insert()
        return runner.submit_request(doc.name)
    return submissions.once(DOCTYPE, request_id, values, save)


@frappe.whitelist(methods=["GET"])
def pending(offset=0):
    user = frappe.session.user
    if not (runner.is_admin(user) or runner.APPROVER_ROLE in runner.roles(user)):
        return {"rows": [], "more": False}
    filters = {"status": "Pending Approval", "requested_by": ["!=", user]}
    if not runner.is_admin(user):
        emp = runner.employee_record(user)
        if not emp or not emp.department:
            return {"rows": [], "more": False}
        filters.update(company=emp.company, department=emp.department)
    offset = max(0, cint(offset))
    rows = frappe.get_list(DOCTYPE, filters=filters, fields=["name"], order_by="creation asc, name asc",
                           start=offset, page_length=21)
    data = []
    for row in rows[:20]:
        doc = frappe.get_doc(DOCTYPE, row.name)
        if actionable(doc, user):
            doc.apply_fieldlevel_read_permissions()
            data.append({key: doc.get(key) for key in
                         ("name","purpose","service_location","needed_by","department","priority","requested_by")})
    return {"rows": data, "more": len(rows)>20}


@frappe.whitelist(methods=["POST"])
def decide(name, decision, reason=""):
    doc = runner._load(name)
    if not actionable(doc, frappe.session.user):
        frappe.throw("لا تملك صلاحية اتخاذ القرار على هذا المشوار", frappe.PermissionError)
    if decision == "approve":
        return runner.approve_request(name)
    if decision == "reject":
        return runner.reject_request(name, reason)
    frappe.throw("قرار غير صالح")


def can_dispatch(doc):
    return runner.is_admin() and route.in_scope(doc) and (
        doc.status == "Approved" or
        (doc.status == "Pending Approval" and actionable(doc, frappe.session.user))
    )


def runner_choices(doc):
    users = [u for u in members(runner.RUNNER_ROLE)
             if u != doc.assigned_runner and runner.assignable(doc, u) and route.in_scope(doc, u)]
    return frappe.get_all("User", filters={"name": ["in", users]}, fields=["name", "full_name"],
                          order_by="full_name asc, name asc") if users else []


@frappe.whitelist(methods=["GET"])
def dispatch_options(name):
    doc = frappe.get_doc(DOCTYPE, name)
    doc.check_permission("read")
    if not can_dispatch(doc):
        frappe.throw("Dispatch unavailable", frappe.PermissionError)
    return runner_choices(doc)


@frappe.whitelist(methods=["GET"])
def reassign_options(name):
    """Runners who may take over an errand that already has one."""
    if not runner.capabilities(name)["reassign"]:
        frappe.throw("Reassignment unavailable", frappe.PermissionError)
    return runner_choices(frappe.get_doc(DOCTYPE, name))


@frappe.whitelist(methods=["GET"])
def running(offset=0):
    """Assigned and started errands a manager can hand over or cancel."""
    if not runner.is_admin():
        return {"rows": [], "more": False}
    offset, now = max(0, cint(offset)), now_datetime()
    found, start = [], 0
    # Department scope is checked per errand, so page over the permitted ones only.
    while len(found) < offset + 21:
        batch = frappe.get_list(DOCTYPE, filters={"status": ["in", ["Assigned", "In Progress"]]},
            fields=["name", "purpose", "service_location", "needed_by", "status", "assigned_runner",
                    "requested_by", "department", "company"],
            order_by="needed_by asc, name asc", start=start, page_length=50)
        found += [row for row in batch if route.in_scope(row)]
        if len(batch) < 50:
            break
        start += 50
    rows = found[offset:offset + 20]
    for row in rows:
        row["runner_name"] = frappe.db.get_value("User", row.assigned_runner, "full_name")
        row["overdue"] = get_datetime(row.needed_by) < now
    return {"rows": rows, "more": len(found) > offset + 20}


@frappe.whitelist(methods=["POST"])
def dispatch(name, assignee):
    doc = runner._load(name)
    doc.check_permission("read")
    if not can_dispatch(doc):
        frappe.throw("Dispatch unavailable", frappe.PermissionError)
    if not runner.assignable(doc, assignee):
        frappe.throw("Select an active runner of the same company other than the requester")
    if doc.status == "Pending Approval":
        with dispatching():
            runner.approve_request(name)
    return runner.assign_runner(name, assignee)


@frappe.whitelist(methods=["GET"])
def my_errands(bucket="due", offset=0):
    if bucket not in ("due", "upcoming", "active"):
        frappe.throw("Unknown errand list")
    user = frappe.session.user
    manager = runner.is_admin(user)  # `summary` tells the phone that this server has the 4.3.0 manager screens.
    if not runner.valid_runner(user):
        return {"rows": [], "more": False, "runner": False, "dispatcher": manager, "summary": manager}
    filters = {"assigned_runner": user, "status": "In Progress" if bucket == "active" else "Assigned"}
    today = getdate()
    if bucket != "active":
        tomorrow = add_days(today, 1)
        filters["needed_by"] = ["<" if bucket == "due" else ">=", str(tomorrow) + " 00:00:00"]
    rows = frappe.get_list(DOCTYPE, filters=filters, fields=["name", "purpose", "service_location", "service_area", "needed_by"],
                           order_by="needed_by asc, name asc", start=max(0, cint(offset)), page_length=21)
    areas = errand_areas.enabled_areas() if rows else []
    for row in rows:
        row["overdue"] = getdate(row.needed_by) < today
        row["area"] = row.pop("service_area") or errand_areas.recognise(row.service_location, areas)
    return {"rows": rows[:20], "more": len(rows) > 20, "runner": True, "dispatcher": manager, "summary": manager}
