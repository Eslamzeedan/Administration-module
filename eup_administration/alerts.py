"""Morning alerts for managers: documents about to expire, and a summary of open work."""
from hashlib import sha256

import frappe
from frappe.utils import add_days, cint, escape_html, fmt_money, get_datetime, getdate, now_datetime

from eup_administration import department_routing as route, reporting, runner
from eup_administration.handoffs import MANAGER, SYSTEM, members, send
from eup_administration.install import ALERT_SETTINGS

SETTINGS = "ADM Settings"
LOG = "ADM Alert Log"
REPORT = "ADM Daily Summary"
EXPIRED_DAYS = 30  # An older expiry stays in the summary but no longer rings.
ARABIC = {"Vehicle License": "رخصة السيارة", "Insurance": "تأمين السيارة", "Inspection": "فحص السيارة",
          "Lease": "عقد إيجار السيارة", "Other": "مستند السيارة", "Driver License": "رخصة السائق",
          "Contract": "عقد", "Maintenance": "صيانة السيارة"}


def setting(field):
    return cint(frappe.db.get_single_value(SETTINGS, field))


def run():
    """Hourly, so a server that was off in the morning still sends the alerts later that day."""
    if now_datetime().hour < min(23, max(0, setting("alert_hour"))):
        return
    if setting("enable_expiry_alerts"):
        send_expiry_alerts()
    if setting("enable_daily_digest"):
        send_digests()


def _lead():
    return max(1, setting("expiry_alert_days") or ALERT_SETTINGS["expiry_alert_days"])


def expiring(fetch):
    """Current documents whose reminder period has begun, soonest first.

    `fetch(doctype, fields, filters)` decides whose records are read. A document that a
    later one replaced is left out, and so are vehicles that are out of service.
    """
    today, lead, found = getdate(), _lead(), []

    def add(doctype, row, item, subject, due, days=None, holder=None):
        due = getdate(due)
        left = (due - today).days
        if left <= (days or lead):
            found.append(frappe._dict(doctype=doctype, name=row.name, company=row.get("company"), item=item,
                                      subject=subject, due=due, days_left=left, lead=days or lead, holder=holder))

    vehicles = {v.name: v for v in fetch("ADM Vehicle", ["name", "company", "license_expiry", "insurance_expiry"],
                                         {"status": ["!=", "Out of Service"]})}
    latest = {}
    for v in vehicles.values():
        # These two dates block trips once they pass, so they count even when a newer document exists.
        for item, field in (("Vehicle License", "license_expiry"), ("Insurance", "insurance_expiry")):
            if v[field]:
                latest[(v.name, item)] = getdate(v[field])
                add("ADM Vehicle", v, item, v.name, v[field])
    documents = [d for d in fetch("ADM Vehicle Document", ["name", "company", "vehicle", "document_type", "expiry_date"],
                                  {"expiry_date": ["is", "set"]}) if d.vehicle in vehicles]
    for d in sorted(documents, key=lambda d: (d.expiry_date, d.name), reverse=True):
        key = (d.vehicle, d.document_type)
        if d.document_type != "Other" and key in latest and getdate(d.expiry_date) <= latest[key]:
            continue
        latest[key] = getdate(d.expiry_date)
        add("ADM Vehicle Document", d, d.document_type, d.vehicle, d.expiry_date)

    for d in fetch("ADM Driver", ["name", "driver_name", "user", "license_expiry"],
                   {"enabled": 1, "license_expiry": ["is", "set"]}):
        add("ADM Driver", d, "Driver License", d.driver_name, d.license_expiry, holder=d.user)

    contracts = {}
    for c in fetch("ADM Contract Register", ["name", "company", "subject", "counterparty", "assigned_to",
                                             "expires_on", "notice_days"], {"expires_on": ["is", "set"]}):
        key = (c.company, (c.counterparty or "").strip(), (c.subject or "").strip())
        if key not in contracts or getdate(c.expires_on) > getdate(contracts[key].expires_on):
            contracts[key] = c
    for c in contracts.values():
        add("ADM Contract Register", c, "Contract", f"{c.subject} · {c.counterparty}", c.expires_on,
            days=cint(c.notice_days), holder=c.assigned_to)

    services, planned = {}, set()
    for m in fetch("ADM Maintenance", ["name", "company", "vehicle", "status", "completed_at", "next_due_date"],
                   {"status": ["!=", "Cancelled"]}):
        if m.status != "Completed":
            planned.add(m.vehicle)
        elif m.vehicle in vehicles and (m.vehicle not in services or m.completed_at > services[m.vehicle].completed_at):
            services[m.vehicle] = m
    for vehicle, m in services.items():
        if m.next_due_date and vehicle not in planned:
            add("ADM Maintenance", m, "Maintenance", vehicle, m.next_due_date)
    return sorted(found, key=lambda r: (r.due, r.doctype, r.name, r.item))


def _everything(doctype, fields, filters):
    return frappe.get_all(doctype, fields=fields, filters=filters, limit_page_length=0)


def _stage(row):
    """The closest reminder point already reached: the full notice period, a week, a day, or expired."""
    if row.days_left < 0:
        return "expired"
    return str(min(limit for limit in (row.lead, 7, 1) if limit <= row.lead and row.days_left <= limit))


def _expiry_title(row):
    what = f"{ARABIC.get(row.item, row.item)}: {row.subject}"
    verb = "موعد" if row.item == "Maintenance" else "انتهاء"
    if row.days_left < 0:
        when = "فات الموعد" if row.item == "Maintenance" else "منتهٍ"
        return escape_html(f"{when} · {what} · {row.due}")
    when = "اليوم" if row.days_left == 0 else "غدًا" if row.days_left == 1 else f"المتبقي بالأيام: {row.days_left}"
    return escape_html(f"{verb} {what} · {row.due} · {when}")


def _once(key, **values):
    """Reserve one alert. The caller sends it in the same transaction."""
    name = sha256(key.encode()).hexdigest()
    if frappe.db.exists(LOG, name):
        return None
    doc = frappe.get_doc({"doctype": LOG, "name": name, **values})
    doc.db_insert()
    return doc


def _guarded(title, work):
    """One damaged record must not stop the other alerts."""
    frappe.db.savepoint("adm_alert")
    try:
        work()
    except frappe.QueryDeadlockError:
        raise  # The database already discarded the whole transaction; the next hour repeats it.
    except Exception:
        frappe.db.rollback(save_point="adm_alert")
        frappe.log_error(title=title)


def _readers(doc):
    for role in (MANAGER, SYSTEM):
        people = [user for user in members(role) if doc.has_permission("read", user=user)]
        if people:
            return people
    return []


def send_expiry_alerts():
    for row in expiring(_everything):
        if row.days_left >= -EXPIRED_DAYS:
            _guarded(f"Expiry alert: {row.name}", lambda row=row: _send_expiry(row))


def _send_expiry(row):
    stage = _stage(row)
    key = "|".join(("expiry", row.doctype, row.name, row.item, str(row.due), stage))
    if frappe.db.exists(LOG, sha256(key.encode()).hexdigest()):
        return
    doc = frappe.get_doc(row.doctype, row.name)
    people = set(_readers(doc))
    if row.holder and frappe.db.get_value("User", row.holder, "enabled") and doc.has_permission("read", user=row.holder):
        people.add(row.holder)
    if not people:
        return  # Not recorded, so the alert goes out once somebody may receive it.
    _once(key, alert_type="Expiry", reference_doctype=row.doctype, reference_name=row.name, due_date=row.due, stage=stage)
    for user in sorted(people):
        send(user, _expiry_title(row), row.doctype, row.name)


WAITING = (
    # DocType, statuses that wait for a decision or an action, subject, date
    ("ADM Service Request", ("Pending Approval", "Approved", "Completed"), "purpose", "needed_by"),
    ("ADM Trip", ("Requested",), "purpose", "planned_start"),
    ("ADM Supply Request", ("Pending Approval", "Approved", "Partially Issued"), "purpose", "needed_by"),
    ("ADM General Service Request", ("Pending Approval", "Approved"), "subject", "needed_by"),
)


def _entry(doctype, row, subject, due, person, status):
    return {"doctype": doctype, "name": row.name, "subject": subject, "department": row.get("department"),
            "person": person, "due": str(due or ""), "status": status}


def digest():
    """Open work and recent Careem spending, limited to what the current user may read."""
    now, today = now_datetime(), getdate()
    late, waiting = [], []
    for row in reporting.rows("ADM Service Request", ["name", "purpose", "department", "company", "requested_by",
            "assigned_runner", "needed_by", "status"], {"needed_by": ["<", now],
            "status": ["in", ["Pending Approval", "Approved", "Assigned", "In Progress"]]}):
        if route.in_scope(row):
            late.append(_entry("ADM Service Request", row, row.purpose, row.needed_by,
                               row.assigned_runner or row.requested_by, row.status))
    for doctype, statuses, subject, date in WAITING:
        for row in reporting.rows(doctype, ["name", "company", "department", "requested_by", "status", subject, date],
                                  {"status": ["in", statuses]}):
            if route.in_scope(row):
                waiting.append(_entry(doctype, row, row[subject], row[date], row.requested_by, row.status))
    for run in reporting.rows("ADM Workflow Run", ["reference_doctype", "reference_name", "current_state"],
                              {"pending_action": ["is", "set"]}):
        row = frappe.db.get_value(run.reference_doctype, run.reference_name,
                                  ["name", "company", "department", "requested_by", "subject"], as_dict=True)
        if row and route.in_scope(row):
            waiting.append(_entry(run.reference_doctype, row, row.subject, None, row.requested_by, run.current_state))
    for rows in (late, waiting):
        rows.sort(key=lambda r: (not r["due"], r["due"], r["name"]))
    soon = [{"doctype": r.doctype, "name": r.name, "item": r.item, "subject": r.subject, "due": str(r.due),
             "days_left": r.days_left} for r in expiring(reporting.rows)]
    yesterday = add_days(today, -1)
    return {"date": str(today), "late": late, "waiting": waiting, "expiring": soon,
            "careem_yesterday": careem(yesterday, yesterday), "careem_month": careem(today.replace(day=1), today)}


def careem(start, end):
    """Rides and cost by currency, by ride date like the errand cost report."""
    return [{"currency": row["currency"], "rides": row["rides"], "cost": row["careem_cost"]}
            for row in reporting.errand_rows({"from_date": start, "to_date": end, "group_by": "Month"}) if row["rides"]]


def _digest_title(data):
    parts = [f"{label}: {len(data[key])}" for key, label in (("late", "مشاوير متأخرة"), ("waiting", "طلبات منتظرة"),
                                                            ("expiring", "مواعيد تنتهي أو منتهية")) if data[key]]
    parts += [f"كريم أمس: {fmt_money(row['cost'], 2)} {row['currency']}" for row in data["careem_yesterday"]]
    return escape_html("ملخص اليوم · " + " · ".join(parts)) if parts else ""


def send_digests():
    for user in members(MANAGER) or members(SYSTEM):
        _guarded(f"Daily summary: {user}", lambda user=user: _send_digest(user))


def _send_digest(user):
    log = _once(f"digest|{user}|{getdate()}", alert_type="Daily Summary", reference_doctype="User",
                reference_name=user, due_date=getdate())
    if not log:
        return
    previous = frappe.session.user
    frappe.set_user(user)  # The summary counts only what this manager may open.
    try:
        title = _digest_title(digest())
    finally:
        frappe.set_user(previous)
    if title:  # A quiet day sends nothing.
        send(user, title, "Report", REPORT, link="/desk/query-report/ADM%20Daily%20Summary")


@frappe.whitelist(methods=["GET"])
def today():
    """The live summary for the phone."""
    if not runner.is_admin():
        frappe.throw(frappe._("Administration Manager required"), frappe.PermissionError)
    return digest()
