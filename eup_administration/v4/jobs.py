"""Opt-in internal SLA escalation, no outbound mail or webhooks."""
import frappe
from frappe.utils import now_datetime
from eup_administration.handoffs import members, notify
from eup_administration.v4.workflow import _load, _audit, save_internal


def escalate():
    if not frappe.conf.get("adm_v4_jobs_enabled"):
        return
    for row in frappe.get_all("ADM Workflow Run", filters={
        "due_at": ["<", now_datetime()], "escalated": 0
    }, fields=["reference_doctype", "reference_name"]):
        # One damaged request must not stop the escalation of the others.
        frappe.db.savepoint("adm_escalation")
        try:
            _escalate(row)
        except frappe.QueryDeadlockError:
            raise  # The database already discarded the whole transaction.
        except Exception:
            frappe.db.rollback(save_point="adm_escalation")
            frappe.log_error(title="V4 escalation: " + row.reference_name,
                             reference_doctype=row.reference_doctype, reference_name=row.reference_name)


def _escalate(row):
    doc, run, policy = _load(row.reference_doctype, row.reference_name)
    if run.escalated or not run.due_at or run.due_at >= now_datetime():
        return
    state = next(s for s in policy.states if s.state == run.current_state)
    if state.is_terminal:
        return
    role = state.escalation_role or "Administration Manager"
    run.escalated = 1
    run.revision += 1
    save_internal(run)
    _audit(doc, run, "SLA Escalation", run.current_state, run.current_state,
           comment="Escalation role: " + role)
    save_internal(frappe.get_doc({
        "doctype": "ADM SLA Escalation", "reference_doctype": doc.doctype,
        "reference_name": doc.name, "company": doc.company,
        "escalation_role": role,
        "state": run.current_state, "due_at": run.due_at,
        "escalation_key": run.name + ":" + str(run.revision)
    }), insert=True)
    notify(doc, members(role), "Service request overdue")
