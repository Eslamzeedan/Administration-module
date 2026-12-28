"""Read-only check of the Desk entry and the errand cost report. Run from the bench's sites folder:

../env/bin/python check-desk.py SITE
"""
import sys

import frappe

TITLE, REPORT = "EuP Administration", "ADM Errand Costs"


def problems():
    from eup_administration import __version__
    from frappe.desk.query_report import run

    print("version:", __version__, "| adm_single_navigation:", frappe.conf.get("adm_single_navigation"))
    icons = {row.name: row for row in frappe.get_all("Desktop Icon", filters={"name": ["like", TITLE + "%"]},
             fields=["name", "hidden", "parent_icon"], order_by="name")}
    for row in icons.values():
        print(row.name, "|", "hidden |" if row.hidden else "SHOWN | " + (row.parent_icon or "main screen"))
    entry = icons.get(TITLE)
    if not entry or entry.hidden or entry.parent_icon:
        yield "the EuP Administration icon is not on the main screen"
    if any(not row.hidden for name, row in icons.items() if name != TITLE):
        yield "an old v2 or v3 icon is still shown"
    if not frappe.utils.cint(frappe.conf.get("adm_single_navigation")):
        yield "adm_single_navigation is not set, so the next migrate hides the icon"
    links = frappe.db.count("Workspace Sidebar Item", {"parent": TITLE, "link_type": "Report", "link_to": REPORT})
    if links != 1:
        yield f"expected one {REPORT} link in the sidebar, found {links}"
    if not frappe.db.exists("Report", REPORT):
        yield f"report {REPORT} is missing"
    else:
        result = run(REPORT, filters={}, ignore_prepared_report=True)
        print("report:", REPORT, "| link:", links, "| runs, rows:", len(result.get("result") or []))


def main(site):
    frappe.init(site, sites_path=".")
    frappe.connect()
    try:
        found = list(problems())
    finally:
        frappe.db.rollback()
        frappe.destroy()
    if found:
        raise SystemExit("STOP: " + "; ".join(found))
    print("DESK READY")


if __name__ == "__main__":
    main(sys.argv[1])
