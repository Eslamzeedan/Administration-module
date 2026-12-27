"""Regressions for review findings 1-5. Requires a disposable test-/staging- site."""
import threading
from contextlib import contextmanager
from unittest.mock import patch

import frappe
from frappe.utils import add_days, now_datetime

from eup_administration import consumables, mobile_errands, mobile_supplies, mobile_work, runner
from eup_administration.tests.base import AdministrationIntegrationTestCase
from eup_administration.v3 import approval, general, inventory
from eup_administration.v4 import dashboard, workflow

APPROVER = "Administration Department Approver"
MANAGER = "Administration Manager"
ERRAND = "ADM Service Request"


class PriorityFixCase(AdministrationIntegrationTestCase):
    def setUp(self):
        super().setUp()
        self.addCleanup(frappe.db.rollback)
        self.department = self.make_department("Requesting")
        self.other_department = self.make_department("Other")
        self.employee = self.person("employee", ["Administration User"])

    def make_department(self, label):
        return frappe.get_doc({"doctype": "Department", "company": self.company,
            "department_name": label + " " + frappe.generate_hash(length=8)}).insert().name

    def person(self, label, roles, department=None):
        email = label + "-" + frappe.generate_hash(length=10) + "@example.com"
        frappe.get_doc({"doctype": "User", "email": email, "first_name": label, "enabled": 1,
            "send_welcome_email": 0, "roles": [{"role": r} for r in roles]}).insert(ignore_permissions=True)
        frappe.get_doc({"doctype": "Employee", "first_name": label, "company": self.company,
            "department": department or self.department, "gender": frappe.get_all("Gender", pluck="name", limit=1)[0],
            "date_of_birth": "1990-01-01", "date_of_joining": "2020-01-01", "status": "Active",
            "user_id": email, "create_user_permission": 0}).insert(ignore_permissions=True)
        return email

    @contextmanager
    def acting(self, user):
        previous = frappe.session.user
        frappe.set_user(user)
        try:
            yield
        finally:
            frappe.set_user(previous)

    @contextmanager
    def routed(self, **rule):
        previous = frappe.conf.get("adm_department_routes")
        frappe.conf.adm_department_routes = {self.department: {"vehicles": [], **rule}}
        try:
            yield
        finally:
            frappe.conf.adm_department_routes = previous

    def errand(self, user=None):
        with self.acting(user or self.employee):
            doc = frappe.get_doc({"doctype": ERRAND, "request_type": frappe.get_meta(ERRAND).get_options("request_type").split("\n")[0] or "Bank",
                "purpose": "Deliver papers", "service_location": "Bank", "needed_by": add_days(now_datetime(), 1)}).insert()
            runner.submit_request(doc.name)
        return doc.name

    def private_upload(self, user):
        """Exactly what a Desk prompt does: a private File without a parent document."""
        with self.acting(user):
            return frappe.get_doc({"doctype": "File", "file_name": frappe.generate_hash(length=8) + ".txt",
                "is_private": 1, "content": frappe.generate_hash(length=30)}).insert()

    def notified(self, name):
        return {(r.for_user, r.subject) for r in frappe.get_all("Notification Log",
            filters={"document_type": ERRAND, "document_name": name}, fields=["for_user", "subject"])}


class TestDeskReceipt(PriorityFixCase):
    def completed(self):
        approver, dispatcher = self.person("approver", [APPROVER]), self.person("dispatcher", [MANAGER])
        courier = self.person("courier", ["Administration Runner"])
        name = self.errand()
        with self.acting(approver):
            runner.approve_request(name)
        with self.acting(dispatcher):
            runner.assign_runner(name, courier)
        receipt, proof = self.private_upload(courier), self.private_upload(courier)
        with self.acting(courier):
            runner.start_errand(name)
            runner.add_careem_ride(name, "Office", "Bank", str(now_datetime()), 55, receipt.file_url)
            runner.complete_errand(name, proof.file_url, "Delivered")
        return name, approver, dispatcher, courier, receipt

    def test_department_approver_reads_receipt_and_closes_desk_errand(self):
        name, approver, _, _, receipt = self.completed()
        with self.acting(approver):
            self.assertTrue(frappe.get_doc("File", receipt.name).has_permission("read"))
            self.assertEqual(runner.close_errand(name)["status"], "Closed")

    def test_foreign_receipt_is_still_rejected(self):
        name, _, _, courier, receipt = self.completed()
        second = self.errand()
        with self.acting("Administrator"):
            runner.approve_request(second)
            runner.assign_runner(second, courier)
        with self.acting(courier):
            runner.start_errand(second)
            with self.assertRaises(frappe.PermissionError):
                runner.add_careem_ride(second, "A", "B", str(now_datetime()), 5, receipt.file_url)

    def test_patch_attaches_receipts_recorded_before_the_fix(self):
        from eup_administration.patches.v4_1 import attach_ride_receipts
        name, approver, _, _, receipt = self.completed()
        blank = {"attached_to_doctype": None, "attached_to_name": None}
        frappe.db.set_value("File", receipt.name, blank)
        with self.acting(approver), self.assertRaises(frappe.PermissionError):
            runner.close_errand(name)
        attach_ride_receipts.execute()
        attach_ride_receipts.execute()
        with self.acting(approver):
            self.assertEqual(runner.close_errand(name)["status"], "Closed")


class TestErrandHandoffs(PriorityFixCase):
    def test_every_handoff_notifies_the_next_person_once(self):
        approver, dispatcher = self.person("approver", [APPROVER]), self.person("dispatcher", [MANAGER])
        courier = self.person("courier", ["Administration Runner"])
        name = self.errand()
        self.assertIn((approver, "مشوار مندوب بانتظار موافقتك"), self.notified(name))
        with self.acting(approver):
            runner.approve_request(name)
        self.assertIn((dispatcher, mobile_errands.AWAITING_DISPATCH), self.notified(name))
        with self.acting(dispatcher):
            runner.assign_runner(name, courier)
        receipt, proof = self.private_upload(courier), self.private_upload(courier)
        with self.acting(courier):
            runner.start_errand(name)
            runner.add_careem_ride(name, "Office", "Bank", str(now_datetime()), 55, receipt.file_url)
            runner.complete_errand(name, proof.file_url, "Delivered")
        self.assertIn((approver, mobile_errands.AWAITING_VERIFICATION), self.notified(name))
        with self.acting(approver):
            rows = mobile_work.queue("pending")["rows"]
            self.assertIn((name, "Completed", False), [(r["name"], r["status"], r.get("can_dispatch")) for r in rows])
            self.assertTrue(runner.capabilities(name)["close"])
            runner.close_errand(name)
            self.assertNotIn(name, [r["name"] for r in mobile_work.queue("pending")["rows"]])
        self.assertIn((self.employee, mobile_errands.CLOSED), self.notified(name))
        rows = frappe.get_all("Notification Log", filters={"document_name": name}, fields=["for_user", "subject"])
        self.assertEqual(len(rows), len(self.notified(name)))

    def test_cancelling_an_assigned_errand_tells_the_runner(self):
        courier = self.person("courier", ["Administration Runner"])
        name = self.errand()
        runner.approve_request(name)
        runner.assign_runner(name, courier)
        runner.cancel_request(name)
        self.assertTrue({(courier, mobile_errands.CANCELLED), (self.employee, mobile_errands.CANCELLED)} <= self.notified(name))

    def test_combined_approve_and_assign_does_not_ask_others_to_dispatch(self):
        self.person("dispatcher", [MANAGER])
        courier = self.person("courier", ["Administration Runner"])
        name = self.errand()
        mobile_errands.dispatch(name, courier)
        self.assertNotIn(mobile_errands.AWAITING_DISPATCH, {s for _, s in self.notified(name)})


class TestDepartmentRouting(PriorityFixCase):
    def test_sole_approver_requesting_falls_back_to_a_manager(self):
        sole = self.person("sole", [APPROVER, "Administration User"])
        manager = self.person("manager", [MANAGER], self.other_department)
        with self.routed():
            name = self.errand(sole)
            self.assertIn(manager, {u for u, _ in self.notified(name)})
            with self.acting(sole), self.assertRaises(frappe.PermissionError):
                runner.approve_request(name)
            with self.acting(manager):
                self.assertEqual(runner.approve_request(name)["status"], "Approved")

    def test_manager_cannot_bypass_an_available_department_approver(self):
        approver = self.person("approver", [APPROVER])
        manager = self.person("manager", [MANAGER], self.other_department)
        with self.routed():
            name = self.errand()
            with self.acting(manager), self.assertRaises(frappe.PermissionError):
                runner.approve_request(name)
            frappe.db.set_value("User", approver, "enabled", 0)
            with self.acting(manager):
                self.assertEqual(runner.approve_request(name)["status"], "Approved")

    def test_manager_never_approves_own_routed_request(self):
        manager = self.person("manager", [MANAGER, "Administration User"])
        with self.routed():
            name = self.errand(manager)
            with self.acting(manager), self.assertRaises(frappe.PermissionError):
                runner.approve_request(name)

    def test_shared_staff_serve_a_routed_department_only_when_listed(self):
        self.person("approver", [APPROVER])
        dispatcher = self.person("dispatcher", [MANAGER], self.other_department)
        courier = self.person("courier", ["Administration Runner"], self.other_department)
        approver = frappe.get_all("Employee", {"department": self.department, "first_name": "approver"}, pluck="user_id")[0]
        with self.routed():
            name = self.errand()
            with self.acting(approver):
                runner.approve_request(name)
            with self.acting(dispatcher), self.assertRaises(frappe.PermissionError):
                runner.assign_runner(name, courier)
        with self.routed(shared_staff=[dispatcher, courier]), self.acting(dispatcher):
            self.assertIn(courier, [r.name for r in mobile_errands.dispatch_options(name)])
            self.assertEqual(runner.assign_runner(name, courier)["status"], "Assigned")

    def test_shared_staff_do_not_gain_approval(self):
        self.person("approver", [APPROVER])
        outsider = self.person("outsider", [APPROVER], self.other_department)
        with self.routed(shared_staff=[outsider]):
            name = self.errand()
            with self.acting(outsider), self.assertRaises(frappe.PermissionError):
                runner.approve_request(name)

    def test_store_actions_are_only_offered_when_permitted(self):
        keeper = self.person("keeper", ["Administration Storekeeper"], self.other_department)
        item = frappe.get_doc({"doctype": "ADM Consumable Item", "item_code": frappe.generate_hash(length=8),
            "item_name": "Paper", "company": self.company, "uom": "Nos", "enabled": 1}).insert()
        with self.acting(self.employee):
            name = mobile_supplies.submit("Office", add_days(now_datetime(), 1), [{"item": item.name, "qty": 2}])["name"]
        consumables.approve_supply_request(name)
        with self.acting(keeper):
            with self.routed():
                self.assertNotIn(name, [r.name for r in mobile_supplies.waiting()["rows"]])
                self.assertFalse(mobile_supplies.detail(name)["can_store"])
            with self.routed(shared_staff=[keeper]):
                self.assertIn(name, [r.name for r in mobile_supplies.waiting()["rows"]])
                self.assertTrue(mobile_supplies.detail(name)["can_store"])


class TestApproverVisibility(PriorityFixCase):
    def test_general_request_is_readable_while_awaiting_and_after_decision(self):
        frappe.db.set_single_value("ADM Settings", "enable_v3_requests", 1)
        frappe.db.set_value("ADM Approval Policy", {"company": self.company}, "enabled", 0)
        frappe.get_doc({"doctype": "ADM Approval Policy", "policy_name": frappe.generate_hash(length=8),
            "company": self.company, "request_type": "General", "enabled": 1,
            "steps": [{"step_number": 1, "approver_role": APPROVER, "same_company": 1, "same_department": 1}]}).insert()
        approver = self.person("approver", [APPROVER])
        outsider = self.person("outsider", [APPROVER], self.other_department)
        with self.acting(self.employee):
            doc = frappe.get_doc({"doctype": "ADM General Service Request", "subject": "Desk",
                "description": "Repair desk", "service_type": "Facilities", "priority": "Normal"}).insert()
        def readable(user):
            return bool(frappe.has_permission(doc.doctype, "read", doc=doc.name, user=user))
        self.assertFalse(readable(approver))
        with self.acting(self.employee):
            case = general.submit(doc.name)["approval_case"]
        self.assertTrue(readable(approver))
        self.assertFalse(readable(outsider))
        self.assertFalse(frappe.has_permission(doc.doctype, "write", doc=doc.name, user=approver))
        with self.acting(approver):
            approval.decide(case, "Approved")
        self.assertTrue(readable(approver))
        self.assertFalse(readable(outsider))

    def test_v4_request_is_readable_while_awaiting_and_after_decision(self):
        kind = "ADM Facility Ticket"
        frappe.db.set_value("ADM Workflow Policy", {"company": self.company, "target_doctype": kind}, {"enabled": 0, "enabled_key": None})
        policy = frappe.get_doc({"doctype": "ADM Workflow Policy", "policy_title": "Visibility", "company": self.company,
            "target_doctype": kind, "enabled": 1, "initial_state": "Draft",
            "states": [{"state": "Draft"}, {"state": "Approved", "is_terminal": 1}],
            "transitions": [{"action": "Review", "from_state": "Draft", "to_state": "Approved",
                "allowed_role": "Administration User", "approval_required": 1, "conditions": "[]"}],
            "approval_bands": [{"transition_action": "Review", "step_number": 1, "approver_role": APPROVER,
                "same_company": 1, "same_department": 1}]}).insert()
        approver = self.person("approver", [APPROVER])
        outsider = self.person("outsider", [APPROVER], self.other_department)
        with self.acting(self.employee):
            doc = frappe.get_doc({"doctype": kind, "subject": "Leak", "company": self.company,
                "department": self.department, "location": "Floor 1", "priority": "High"}).insert()
            workflow.start(kind, doc.name, policy.name)
            revision = workflow.transition(kind, doc.name, "Review", 1)["revision"]
        with self.acting(outsider), self.assertRaises(frappe.PermissionError):
            workflow.available(kind, doc.name)
        with self.acting(approver):
            self.assertIn(doc.name, [r["name"] for r in dashboard.inbox()])
            self.assertTrue(workflow.available(kind, doc.name)["can_decide"])
            workflow.decide(kind, doc.name, "Approved", revision)
            frappe.get_doc(kind, doc.name).check_permission("read")
            self.assertFalse(frappe.has_permission(kind, "write", doc=doc.name))


class TestStockRace(PriorityFixCase):
    """The rival movement commits after this transaction has already read its snapshot."""

    def setUp(self):
        super().setUp()
        self.item = frappe.get_doc({"doctype": "ADM Consumable Item", "item_code": frappe.generate_hash(length=8),
            "item_name": "Paper", "company": self.company, "uom": "Nos", "enabled": 1}).insert().name
        self.location = frappe.get_doc({"doctype": "ADM Consumable Location",
            "location_name": frappe.generate_hash(length=8), "company": self.company, "enabled": 1}).insert().name
        consumables.receive_consumables(self.item, self.location, 10, "Opening")
        frappe.db.commit()  # The rival connection must see the fixtures.
        self.addCleanup(self.remove)

    def remove(self):
        frappe.db.rollback()
        frappe.db.delete("ADM Consumable Transaction", {"item": self.item})
        frappe.db.delete("ADM Consumable Item", {"name": self.item})
        frappe.db.delete("ADM Consumable Location", {"name": self.location})
        frappe.db.commit()

    def rival_issue(self, qty):
        site, sites_path, errors = frappe.local.site, frappe.local.sites_path, []
        def work():
            try:
                frappe.init(site, sites_path=sites_path)
                frappe.connect()
                frappe.set_user("Administrator")
                consumables._lock("ADM Consumable Item", self.item)
                consumables._post_movement(item=self.item, location=self.location, kind="Issue", qty=qty)
                frappe.db.commit()
            except Exception as error:
                errors.append(error)
            finally:
                frappe.destroy()
        thread = threading.Thread(target=work)
        thread.start()
        thread.join(30)
        self.assertFalse(thread.is_alive())
        self.assertEqual(errors, [])

    @contextmanager
    def rival_before_item_lock(self, qty):
        original, fired = consumables._lock, []
        def lock(doctype, name):
            if doctype == "ADM Consumable Item" and not fired and threading.current_thread() is threading.main_thread():
                fired.append(1)
                self.rival_issue(qty)
            return original(doctype, name)
        with patch.object(consumables, "_lock", lock), patch.object(inventory, "_lock", lock):
            yield

    def balance(self):
        frappe.db.rollback()
        return float(consumables._fetch_stock(self.item, self.location))

    def test_second_issue_sees_the_committed_balance(self):
        frappe.db.get_value("ADM Consumable Item", self.item, "enabled")
        with self.rival_before_item_lock(8), self.assertRaises(frappe.ValidationError):
            consumables._lock("ADM Consumable Item", self.item)
            consumables._post_movement(item=self.item, location=self.location, kind="Issue", qty=8)
        self.assertEqual(self.balance(), 2)

    def test_reconcile_adjusts_from_the_committed_balance(self):
        frappe.db.get_value("ADM Consumable Item", self.item, "enabled")
        with self.rival_before_item_lock(4):
            try:
                consumables.reconcile_consumables(self.item, self.location, 9, "Count")
                frappe.db.commit()
                self.assertEqual(self.balance(), 9)
            except frappe.ValidationError:
                self.assertEqual(self.balance(), 6)

    def test_count_posting_detects_a_movement_after_submission(self):
        count = frappe.get_doc({"doctype": "ADM Stock Count", "company": self.company, "location": self.location,
            "reason": "Monthly", "count_date": now_datetime().date(), "lines": [{"item": self.item, "counted_qty": 9}]}).insert()
        inventory.submit_count(count.name)
        frappe.db.set_value("ADM Stock Count", count.name, "status", "Approved")
        with self.rival_before_item_lock(4), self.assertRaisesRegex(frappe.ValidationError, "Stock changed"):
            inventory.post_count(count.name)
        self.assertEqual(self.balance(), 6)
