"""Record who took each earlier Careem ride, before errands could change hands on the phone."""
import frappe


def execute():
    rides = frappe.get_all("ADM Careem Ride", filters={"parenttype": "ADM Service Request", "runner": ["is", "not set"]},
                           fields=["name", "parent", "receipt"], limit_page_length=0)
    for ride in rides:
        # The runner uploaded the receipt, and keeps the ride even after a handover.
        owners = set(frappe.get_all("File", filters={"file_url": ride.receipt, "attached_to_doctype": "ADM Service Request",
                                                     "attached_to_name": ride.parent}, pluck="owner"))
        owner = owners.pop() if len(owners) == 1 else None
        if not owner or not frappe.db.exists("Has Role", {"parenttype": "User", "parent": owner,
                                                          "role": "Administration Runner"}):
            owner = frappe.db.get_value("ADM Service Request", ride.parent, "assigned_runner")
        if owner:
            frappe.db.set_value("ADM Careem Ride", ride.name, "runner", owner, update_modified=False)
