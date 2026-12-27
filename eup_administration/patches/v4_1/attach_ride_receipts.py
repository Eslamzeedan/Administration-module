"""Link receipts recorded from Desk to their errand so approvers can verify them."""
import frappe


def execute():
    if not frappe.db.table_exists("ADM Careem Ride"):
        return
    parents = {}
    for ride in frappe.get_all("ADM Careem Ride", filters={
            "parenttype": "ADM Service Request", "receipt": ["is", "set"]}, fields=["parent", "receipt"]):
        parents.setdefault(ride.receipt, set()).add(ride.parent)
    for url, names in parents.items():
        if len(names) != 1:
            continue  # An ambiguous receipt needs a human decision.
        files = frappe.get_all("File", filters={"file_url": url, "is_private": 1},
                               fields=["name", "attached_to_doctype"], limit=2)
        if len(files) == 1 and not files[0].attached_to_doctype:
            frappe.db.set_value("File", files[0].name, {
                "attached_to_doctype": "ADM Service Request", "attached_to_name": names.pop()},
                update_modified=False)
