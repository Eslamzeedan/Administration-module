from frappe import _

from eup_administration.reporting import errand_rows

GROUPS = {
    "month": {"label": "Month", "fieldtype": "Data", "width": 100},
    "department": {"label": "Department", "fieldtype": "Link", "options": "Department", "width": 180},
    "runner": {"label": "Runner", "fieldtype": "Link", "options": "User", "width": 220},
}
MEASURES = [
    {"fieldname": "completed", "label": "Completed Errands", "fieldtype": "Int", "width": 130},
    {"fieldname": "average_hours", "label": "Average Execution (Hours)", "fieldtype": "Float", "precision": 1, "width": 170},
    {"fieldname": "late", "label": "Completed Late", "fieldtype": "Int", "width": 120},
    {"fieldname": "without_careem", "label": "Without Careem", "fieldtype": "Int", "width": 130},
    {"fieldname": "rides", "label": "Careem Rides", "fieldtype": "Int", "width": 120},
    {"fieldname": "careem_cost", "label": "Careem Cost", "fieldtype": "Currency", "options": "currency", "width": 140},
    {"fieldname": "average_fare", "label": "Average Fare", "fieldtype": "Currency", "options": "currency", "width": 130},
    {"fieldname": "currency", "label": "Currency", "fieldtype": "Link", "options": "Currency", "width": 90},
]


def average(total, count):
    return round(total / count, 2) if count else None


def execute(filters=None):
    data = errand_rows(filters)
    for row in data:
        row["average_hours"] = average(row["hours"], row["timed"])
        row["average_fare"] = average(row["careem_cost"], row["rides"])
    columns = [{"fieldname": key, **column} for key, column in GROUPS.items() if data and key in data[0]] + MEASURES
    return [{**column, "label": _(column["label"])} for column in columns], data, None, None, summary(data)


def summary(data):
    """Totals across all rows; averages must not be summed in a total row."""
    if not data:
        return []
    totals = {key: sum(row[key] for row in data) for key in ("completed", "late", "timed", "hours", "rides")}
    cards = [{"label": _("Completed Errands"), "value": totals["completed"], "datatype": "Int"},
             {"label": _("Average Execution (Hours)"), "value": average(totals["hours"], totals["timed"]) or 0, "datatype": "Float"},
             {"label": _("Completed Late"), "value": totals["late"], "datatype": "Int"},
             {"label": _("Careem Rides"), "value": totals["rides"], "datatype": "Int"}]
    for currency in sorted({row["currency"] or "" for row in data}):
        cards.append({"label": _("Careem Cost"), "datatype": "Currency", "currency": currency,
                      "value": sum(row["careem_cost"] for row in data if (row["currency"] or "") == currency)})
    return cards
