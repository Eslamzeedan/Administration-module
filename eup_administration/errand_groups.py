"""Give one runner several approved errands in the same area, to save separate rides."""
import frappe
from frappe.utils import getdate, now_datetime

from eup_administration import department_routing as route, errand_areas, runner
from eup_administration.handoffs import members

DOCTYPE = "ADM Service Request"
FIELDS = ["name", "purpose", "service_location", "service_area", "needed_by", "priority", "status",
          "assigned_runner", "requested_by", "department", "company"]
MAX_GROUP = 20


def _rows(statuses):
    found = frappe.get_list(DOCTYPE, filters={"status": ["in", statuses]}, fields=FIELDS,
                            order_by="needed_by asc, name asc", limit_page_length=0)
    return [row for row in found if route.in_scope(row)]


def _place(row, areas):
    """An area, or the exact address when no known area is named in it."""
    area = row.service_area or errand_areas.recognise(row.service_location, areas)
    return ("area", area) if area else ("address", " ".join(errand_areas.words(row.service_location)))


def _runner_pool():
    """Active runners with the company of their active Employee record."""
    pool = {}
    for user in members(runner.RUNNER_ROLE):
        employee = runner.employee_record(user)
        if employee and runner.valid_runner(user):
            pool[user] = employee.company
    return pool


@frappe.whitelist(methods=["GET"])
def suggestions():
    """Approved errands of one area and day, with the runners already going there.

    Overdue errands count as today's. A single approved errand is suggested only when
    a runner already has an unfinished errand in the same area that day.
    """
    if not runner.is_admin():
        return {"groups": []}
    areas, today, now = errand_areas.enabled_areas(), getdate(), now_datetime()
    groups = {}
    for row in _rows(["Approved", "Assigned", "In Progress"]):
        place = _place(row, areas)
        if not place[1]:
            continue
        day = today if row.status == "In Progress" else max(getdate(row.needed_by), today)
        group = groups.setdefault((day, row.company, place), {"waiting": [], "active": []})
        group["waiting" if row.status == "Approved" else "active"].append(row)
    pool, result = _runner_pool(), []
    for (day, company, (kind, label)), group in sorted(groups.items(), key=lambda item: item[0]):
        waiting, active = group["waiting"][:MAX_GROUP], group["active"]
        if not waiting or len(waiting) + len(active) < 2:
            continue
        going = {}
        for row in active:
            going[row.assigned_runner] = going.get(row.assigned_runner, 0) + 1
        choices = [user for user, home in pool.items() if home == company
                   and all(user != row.requested_by and route.in_scope(row, user) for row in waiting)]
        if len(waiting) == 1 and not set(choices) & set(going):
            continue  # Nobody who already goes there can take it, so there is nothing to combine.
        names = dict(frappe.get_all("User", filters={"name": ["in", choices]}, fields=["name", "full_name"],
                                    as_list=True)) if choices else {}
        result.append({
            "area": label if kind == "area" else waiting[0].service_location, "day": str(day),
            "errands": [{**{key: row[key] for key in ("name", "purpose", "service_location", "needed_by", "priority", "department")},
                         "overdue": row.needed_by < now} for row in waiting],
            "runners": sorted(({"name": user, "full_name": names.get(user) or user, "going": going.get(user, 0)}
                               for user in choices), key=lambda r: (-r["going"], r["full_name"], r["name"])),
        })
    return {"groups": result}


@frappe.whitelist(methods=["POST"])
def assign(names, assignee):
    """Assign every selected errand to one runner, or none of them."""
    names = frappe.parse_json(names) if isinstance(names, str) else names
    if not isinstance(names, list) or not names or not all(isinstance(name, str) for name in names):
        frappe.throw(frappe._("Select at least one errand"))
    names = sorted(set(names))  # One lock order, so two dispatchers cannot deadlock.
    if len(names) > MAX_GROUP:
        frappe.throw(frappe._("Select up to {0} errands").format(MAX_GROUP))
    for name in names:
        doc = runner._load(name)
        doc.check_permission("read")
        if doc.status == "Assigned" and doc.assigned_runner == assignee:
            continue  # A resend after a lost reply.
        if doc.status != "Approved":
            frappe.throw(frappe._("Errand {0} is no longer waiting for a runner. Nothing was assigned; reload the list.").format(name))
        runner.assign_runner(name, assignee)
    return {"assigned": names, "runner": assignee}
