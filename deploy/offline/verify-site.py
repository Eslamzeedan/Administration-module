"""Read-only production assertions used by the offline updater."""
import hashlib
import json
from pathlib import Path
import sys

import frappe

SITE = "erp.eup-cairo.local"
RECORD_TYPES = (
    "ADM Service Request", "ADM Trip", "ADM Supply Request", "ADM Meeting Booking",
    "ADM Consumable Transaction", "ADM General Service Request", "ADM Facility Ticket",
    "ADM Parcel", "ADM Equipment Booking", "ADM Admin Custody",
)


def records():
    result = {}
    for doctype in RECORD_TYPES:
        if not frappe.db.table_exists(doctype):
            continue
        names = frappe.get_all(doctype, pluck="name", order_by="name asc", limit_page_length=0)
        result[doctype] = [len(names), hashlib.sha256(json.dumps(names, ensure_ascii=False).encode()).hexdigest()]
    return result


def main():
    operation = sys.argv[1]
    frappe.init(site=SITE, sites_path=".")
    frappe.connect()
    try:
        import eup_administration
        if "eup_administration" not in frappe.get_installed_apps():
            raise SystemExit("EuP Administration must already be installed")
        if frappe.conf.get("adm_fcm_project_id") == "eup-administration":
            raise SystemExit("Stage Firebase configuration was found on production")
        if operation == "preflight":
            if eup_administration.__version__ != sys.argv[2]:
                raise SystemExit(f"Expected installed code version {sys.argv[2]}")
            print(int(bool(int(frappe.conf.get("maintenance_mode") or 0))))
        elif operation == "record":
            Path(sys.argv[2]).write_text(json.dumps(records()), encoding="utf8")
        elif operation == "maintenance":
            print(int(bool(int(frappe.conf.get("maintenance_mode") or 0))))
        elif operation == "navigation-unset":
            print(int(frappe.conf.get("adm_single_navigation") is None))
        elif operation in {"verify", "records-match"}:
            previous = json.loads(Path(sys.argv[2]).read_text(encoding="utf8"))
            current = records()
            if any(current.get(doctype) != signature for doctype, signature in previous.items()):
                raise SystemExit("Business record IDs differ from the pre-upgrade snapshot; inspect while in maintenance")
            if operation == "records-match":
                return
            if eup_administration.__version__ != "4.3.0":
                raise SystemExit("Expected loaded version 4.3.0")
            for name in ("ADM Submission Claim", "ADM Push Device", "ADM Errand Area", "ADM Alert Log"):
                if not frappe.db.table_exists(name):
                    raise SystemExit(f"Missing table after migration: {name}")
            for doctype, column in (("ADM Careem Ride", "runner"), ("ADM Service Request", "service_area")):
                if not frappe.db.has_column(doctype, column):
                    raise SystemExit(f"Missing column after migration: {doctype}.{column}")
            print("Business record IDs verified. EuP Administration is 4.3.0.")
        else:
            raise SystemExit("Unknown verification operation")
    finally:
        frappe.destroy()


if __name__ == "__main__":
    main()
