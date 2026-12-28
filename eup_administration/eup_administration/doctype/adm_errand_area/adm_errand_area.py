import frappe
from frappe.model.document import Document

from eup_administration.errand_areas import words


class ADMErrandArea(Document):
    def validate(self):
        self.aliases = "\n".join(line.strip() for line in (self.aliases or "").splitlines() if line.strip())
        # A one-letter spelling would claim unrelated addresses.
        for spelling in [self.area_name, *self.aliases.splitlines()]:
            if len("".join(words(spelling))) < 2:
                frappe.throw(frappe._("Each spelling needs at least two letters or digits"))
