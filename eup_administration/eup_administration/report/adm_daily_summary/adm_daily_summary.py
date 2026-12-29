from frappe import _

from eup_administration.alerts import digest

COLUMNS = [
    {"fieldname": "section", "label": "Section", "fieldtype": "Data", "width": 150},
    {"fieldname": "doctype", "label": "Record Type", "fieldtype": "Link", "options": "DocType", "width": 170},
    {"fieldname": "name", "label": "Record", "fieldtype": "Dynamic Link", "options": "doctype", "width": 180},
    {"fieldname": "subject", "label": "Subject", "fieldtype": "Data", "width": 240},
    {"fieldname": "status", "label": "Status", "fieldtype": "Data", "width": 140},
    {"fieldname": "due", "label": "Due", "fieldtype": "Datetime", "width": 150},
    {"fieldname": "person", "label": "Person", "fieldtype": "Link", "options": "User", "width": 200},
    {"fieldname": "department", "label": "Department", "fieldtype": "Link", "options": "Department", "width": 160},
]


def execute(filters=None):
    data = digest()
    rows = [{**row, "status": _(row["status"]), "section": _(label)}
            for key, label in (("late", "Late Errands"), ("waiting", "Waiting Requests")) for row in data[key]]
    rows += [{**row, "status": _(row["item"]), "section": _("Expired") if row["days_left"] < 0 else _("Expiring Soon")}
             for row in data["expiring"]]
    cards = [{"label": _("Late Errands"), "value": len(data["late"]), "datatype": "Int"},
             {"label": _("Waiting Requests"), "value": len(data["waiting"]), "datatype": "Int"},
             {"label": _("Expired or Expiring"), "value": len(data["expiring"]), "datatype": "Int"}]
    for key, label in (("careem_yesterday", "Careem Yesterday"), ("careem_month", "Careem This Month")):
        cards += [{"label": _(label), "value": row["cost"], "datatype": "Currency", "currency": row["currency"]}
                  for row in data[key]]
    return [{**column, "label": _(column["label"])} for column in COLUMNS], rows, None, None, cards
