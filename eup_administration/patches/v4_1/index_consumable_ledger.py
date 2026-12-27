"""Stock postings lock the ledger rows of one item and location, not the whole ledger."""
import frappe


def execute():
    frappe.db.add_index("ADM Consumable Transaction", ["item", "location"], "adm_v4_item_location")
