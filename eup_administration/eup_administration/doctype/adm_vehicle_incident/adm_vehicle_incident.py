import frappe
from frappe.model.document import Document


class ADMVehicleIncident(Document):
    def validate(self):
        company = frappe.db.get_value("ADM Vehicle", self.vehicle, "company")
        if self.company and company and self.company != company:
            frappe.throw("Vehicle incident company mismatch")
        self.company = company or self.company
