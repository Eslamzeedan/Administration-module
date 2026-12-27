"""Regressions for review findings 6-15. Requires a disposable test-/staging- site."""
from uuid import uuid4

import frappe
from frappe.utils import add_days, add_to_date, now_datetime

from eup_administration import (consumables, department_routing as route, mobile_errands, mobile_supplies,
                                mobile_work, runner, services)
from eup_administration.tests.test_priority_fixes import APPROVER, ERRAND, MANAGER, PriorityFixCase
from eup_administration.v3 import approval, general
from eup_administration.v4 import jobs, operations, portal, workflow

KEEPER = "Administration Storekeeper"
TICKET = "ADM Facility Ticket"


class ReviewCase(PriorityFixCase):
    def setUp(self):
        super().setUp()
        self.approver = self.person("approver", [APPROVER, "Administration User"])
        self.manager = self.person("manager", [MANAGER])
        self.courier = self.person("courier", ["Administration Runner"])

    def subjects(self, doc, user):
        return frappe.get_all("Notification Log", filters={"document_type": doc.doctype,
            "document_name": doc.name, "for_user": user}, pluck="subject")

    def second_company(self):
        name = "Other " + frappe.generate_hash(length=8)
        frappe.db.sql("""INSERT INTO `tabCompany` (name, creation, modified, owner, modified_by, docstatus,
            company_name, abbr, default_currency, country) VALUES (%s, NOW(), NOW(), 'Administrator', 'Administrator', 0,
            %s, %s, 'EGP', 'Egypt')""", (name, name, name[-8:]))
        return name

    def trip(self, user=None, request_id=None):
        with self.acting(user or self.employee):
            return frappe.get_doc("ADM Trip", mobile_work.request_car(self.trip_values(), request_id)["name"])

    def trip_values(self, purpose="Visit"):
        start = add_days(now_datetime(), 2)
        return {"purpose": purpose, "origin": "Office", "destination": "Bank", "passenger_count": 1,
                "planned_start": str(start), "planned_end": str(add_to_date(start, hours=2))}

    def supply_values(self):
        hash_ = frappe.generate_hash(length=8)
        self.location = frappe.get_doc({"doctype": "ADM Consumable Location", "company": self.company,
            "location_name": "Store " + hash_, "enabled": 1}).insert().name
        self.item = frappe.get_doc({"doctype": "ADM Consumable Item", "company": self.company, "item_name": "Pen " + hash_,
            "item_code": "PEN-" + hash_, "uom": frappe.get_all("UOM", pluck="name", limit=1)[0], "enabled": 1}).insert().name
        return ["Office", str(add_days(now_datetime(), 1).date()), [{"item": self.item, "qty": 2}]]

    def policy(self, transitions, states, bands, target=TICKET):
        for name in frappe.get_all("ADM Workflow Policy", filters={"company": self.company,
                "target_doctype": target, "enabled": 1}, pluck="name"):
            frappe.db.set_value("ADM Workflow Policy", name, "enabled", 0)
        return frappe.get_doc({"doctype": "ADM Workflow Policy", "policy_title": "P " + frappe.generate_hash(length=6),
            "company": self.company, "target_doctype": target, "enabled": 1, "initial_state": states[0]["state"],
            "states": states, "transitions": transitions, "approval_bands": bands}).insert().name


class TestRouting(ReviewCase):
    def test_misspelled_department_closes_instead_of_opening(self):
        previous = frappe.conf.get("adm_department_routes")
        self.addCleanup(lambda: frappe.conf.update(adm_department_routes=previous))
        doc = self.trip()
        frappe.conf.adm_department_routes = {self.other_department: {"vehicles": []}}
        self.assertIsNone(route.policy(doc))
        outsider = self.person("outsider", [MANAGER], self.other_department)
        self.assertTrue(route.in_scope(doc, outsider))
        for broken in ({"No such department": {"vehicles": []}}, ["x"], "x"):
            frappe.conf.adm_department_routes = broken
            self.assertFalse(route.in_scope(doc, outsider))
            self.assertFalse(route.fleet_match(doc, vehicle=self.vehicle.name))
        with self.acting(outsider), self.assertRaises(frappe.PermissionError):
            services.assign_trip(doc.name, self.vehicle.name, self.driver.name)

    def test_storekeeper_list_survives_broken_rules(self):
        keeper = self.person("keeper", [KEEPER])
        for broken in ({"No such department": "x"}, ["x"], {self.department: "x"}):
            previous = frappe.conf.get("adm_department_routes")
            frappe.conf.adm_department_routes = broken
            try:
                with self.acting(keeper):
                    self.assertIn("rows", mobile_supplies.waiting())
            finally:
                frappe.conf.adm_department_routes = previous

    def test_request_without_department_is_refused_when_routed(self):
        user = self.make_user("nodept-" + frappe.generate_hash(length=8), "Administration User")
        self.requester_user = user
        self.assertTrue(self.new_trip().name)
        with self.routed(), self.assertRaisesRegex(frappe.ValidationError, "department"):
            self.new_trip()

    def test_own_request_can_be_cancelled_by_routed_manager(self):
        with self.routed():
            doc = self.trip(self.manager)
            with self.acting(self.manager):
                services.cancel_trip(doc.name)


class TestRoutedPolicies(ReviewCase):
    finish = {"action": "Finish", "from_state": "Approved", "to_state": "Done",
              "allowed_role": MANAGER, "conditions": "[]"}
    states = [{"state": "New"}, {"state": "Approved"}, {"state": "Done", "is_terminal": 1}]

    def bands(self, action):
        return [{"transition_action": action, "step_number": 1, "approver_role": APPROVER,
                 "same_company": 1, "same_department": 1, "allow_delegation": 0}]

    def create(self, policy):
        with self.acting(self.employee):
            return frappe.get_doc(TICKET, portal.create_request(TICKET,
                {"subject": "Broken lamp", "location": "Office", "priority": "High"}, policy)["name"])

    def revision(self, doc):
        return frappe.db.get_value("ADM Workflow Run", {"reference_name": doc.name}, "revision")

    def test_custom_action_names_work_in_a_routed_department(self):
        operator = self.person("operator", ["Administration Coordinator"])
        name = self.policy([
            {"action": "Send", "from_state": "New", "to_state": "Approved", "allowed_role": "Administration User",
             "approval_required": 1, "submit_on_create": 1, "conditions": "[]"},
            {"action": "Finish", "from_state": "Approved", "to_state": "Done", "allowed_role": "Administration Coordinator",
             "requires_operator": 1, "conditions": "[]"}], self.states, self.bands("Send"))
        with self.routed():
            doc = self.create(name)
            self.assertEqual(self.subjects(doc, self.approver), ["Service request awaiting approval"])
            with self.acting(self.approver):
                workflow.decide(TICKET, doc.name, "Approved", self.revision(doc))
            self.assertEqual(self.subjects(doc, self.employee), ["Service request approved"])
            with self.acting(operator), self.assertRaises(frappe.PermissionError):
                workflow.transition(TICKET, doc.name, "Finish", self.revision(doc))
            with self.acting(self.manager):
                operations.assign_operator(TICKET, doc.name, operator)
            self.assertEqual(self.subjects(doc, operator), ["A service request was assigned to you"])
            with self.acting(operator):
                workflow.transition(TICKET, doc.name, "Finish", self.revision(doc))
            self.assertIn("Service request completed", self.subjects(doc, self.employee))

    def test_policy_without_a_requester_step_can_still_be_created(self):
        name = self.policy([{"action": "Triage", "from_state": "New", "to_state": "Approved",
            "allowed_role": MANAGER, "approval_required": 1, "conditions": "[]"}, self.finish], self.states, self.bands("Triage"))
        with self.routed():
            self.assertEqual(self.create(name).workflow_state, "New")

    def test_two_step_approval_notifies_the_next_step_and_escalation_isolates_failures(self):
        second = self.person("second", [MANAGER])
        name = self.policy([{"action": "Send", "from_state": "New", "to_state": "Approved",
            "allowed_role": "Administration User", "approval_required": 1, "conditions": "[]"}, self.finish],
            [{"state": "New", "sla_hours": 1, "escalation_role": MANAGER}, *self.states[1:]],
            self.bands("Send") + [{"transition_action": "Send", "step_number": 2, "approver_role": MANAGER,
             "same_company": 1, "same_department": 1, "allow_delegation": 0}])
        doc, broken = self.create(name), self.create(name)
        with self.acting(self.employee):
            workflow.transition(TICKET, doc.name, "Send", self.revision(doc))
        self.assertEqual(self.subjects(doc, second), [])
        with self.acting(self.approver):
            workflow.decide(TICKET, doc.name, "Approved", self.revision(doc))
        self.assertEqual(self.subjects(doc, second), ["Service request awaiting approval"])
        self.assertEqual(self.subjects(doc, self.employee), [])
        past = add_to_date(now_datetime(), hours=-1)
        frappe.db.set_value("ADM Workflow Run", {"reference_name": ["in", [doc.name, broken.name]]}, "due_at", past)
        frappe.db.set_value("ADM Workflow Run", {"reference_name": broken.name}, {"current_state": "Gone", "due_at": add_days(past, -1)})
        frappe.conf.adm_v4_jobs_enabled = True
        self.addCleanup(frappe.conf.pop, "adm_v4_jobs_enabled", None)
        jobs.escalate()
        self.assertIn("Service request overdue", self.subjects(doc, second))
        self.assertFalse(frappe.db.exists("ADM SLA Escalation", {"reference_name": broken.name}))


class TestErrandAuthority(ReviewCase):
    def started(self):
        name = self.errand()
        with self.acting(self.approver):
            runner.approve_request(name)
        with self.acting(self.manager):
            runner.assign_runner(name, self.courier)
        with self.acting(self.courier):
            runner.start_errand(name)
            runner.add_careem_ride(name, "Office", "Bank", str(now_datetime()), 55, self.private_upload(self.courier).file_url)
        return name

    def test_manager_cannot_approve_own_errand_without_routing(self):
        name = self.errand(self.manager)
        with self.acting(self.manager):
            self.assertFalse(runner.capabilities(name)["approve"])
            with self.assertRaises(frappe.PermissionError):
                runner.approve_request(name)
        with self.acting(self.person("other", [MANAGER])):
            self.assertEqual(runner.approve_request(name)["status"], "Approved")

    def test_requester_cannot_be_the_runner(self):
        both = self.person("both", ["Administration User", "Administration Runner"])
        name = self.errand(both)
        with self.acting(self.manager):
            runner.approve_request(name)
            with self.assertRaises(frappe.ValidationError):
                runner.assign_runner(name, both)

    def test_reassignment_keeps_rides_and_hands_over(self):
        name, second = self.started(), self.person("second", ["Administration Runner"])
        with self.acting(self.approver), self.assertRaises(frappe.PermissionError):
            runner.reassign_runner(name, second, "Sick")
        with self.acting(self.manager):
            with self.assertRaisesRegex(frappe.ValidationError, "reason"):
                runner.reassign_runner(name, second, " ")
            self.assertTrue(runner.capabilities(name)["reassign"])
            self.assertEqual(runner.reassign_runner(name, second, "Sick")["status"], "Assigned")
        self.assertIn((self.courier, mobile_errands.HANDED_OVER), self.notified(name))
        self.assertIn(second, {u for u, _ in self.notified(name)})
        with self.acting(self.courier), self.assertRaises(frappe.PermissionError):
            runner.start_errand(name)
        proof = self.private_upload(second)
        with self.acting(second):
            runner.start_errand(name)
            runner.complete_errand(name, proof.file_url, "Done")
        with self.acting(self.approver):
            self.assertEqual(runner.close_errand(name)["status"], "Closed")
        self.assertEqual(len(frappe.get_doc(ERRAND, name).rides), 1)

    def test_only_a_manager_cancels_a_running_errand_with_a_reason(self):
        name = self.started()
        with self.acting(self.employee), self.assertRaises(frappe.PermissionError):
            runner.cancel_request(name, "x")
        with self.acting(self.manager):
            with self.assertRaisesRegex(frappe.ValidationError, "reason"):
                runner.cancel_request(name)
            self.assertEqual(runner.cancel_request(name, "Bank closed")["status"], "Cancelled")
        self.assertTrue(frappe.db.exists("Comment", {"reference_name": name, "content": ["like", "%Bank closed%"]}))

    def test_errand_can_finish_without_a_careem_ride(self):
        name = self.errand()
        with self.acting(self.approver):
            runner.approve_request(name)
        with self.acting(self.manager):
            runner.assign_runner(name, self.courier)
        proof = self.private_upload(self.courier).file_url
        with self.acting(self.courier):
            runner.start_errand(name)
            with self.assertRaises(frappe.ValidationError):
                runner.complete_errand(name, None, "Walked")
            with self.assertRaisesRegex(frappe.ValidationError, "notes"):
                runner.complete_errand(name, proof, " ")
            self.assertEqual(runner.complete_errand(name, proof, "Walked")["status"], "Completed")
        with self.acting(self.approver):
            self.assertEqual(runner.close_errand(name)["status"], "Closed")
        self.assertEqual(frappe.db.get_value(ERRAND, name, "actual_transport_cost"), 0)

    def test_identical_images_on_two_errands_do_not_block_each_other(self):
        names, content = [self.errand(), self.errand()], frappe.generate_hash(length=30)
        for name in names:
            with self.acting("Administrator"):
                runner.approve_request(name)
                runner.assign_runner(name, self.courier)
            with self.acting(self.courier):
                runner.start_errand(name)
                file = frappe.get_doc({"doctype": "File", "file_name": "same.txt", "is_private": 1, "content": content}).insert()
                runner.add_careem_ride(
                    name, "A", "B", str(now_datetime()), 5, file.file_url)
        self.assertEqual(frappe.db.count("File", {"file_url": file.file_url}), 2)
        with self.acting(self.courier):
            for name in names:
                runner.complete_errand(name, file.file_url, "Done")


class TestOdometer(ReviewCase):
    def running(self, start=1000):
        doc = self.assigned()
        frappe.set_user(self.driver_user)
        services.start_trip(doc.name, start, "gap" if start != 1000 else None)
        return doc

    def last(self):
        return frappe.db.get_value("ADM Vehicle", self.vehicle.name, "last_odometer")

    def test_extra_digit_is_refused_for_a_driver(self):
        doc = self.assigned()
        frappe.set_user(self.driver_user)
        with self.assertRaisesRegex(frappe.ValidationError, "Check the digits"):
            services.start_trip(doc.name, 10000, "gap")
        services.start_trip(doc.name, 1000)
        with self.assertRaisesRegex(frappe.ValidationError, "Check the digits"):
            services.end_trip(doc.name, 10500)
        services.end_trip(doc.name, 1050)
        self.assertEqual(self.last(), 1050)

    def test_correction_fixes_completed_trip_and_vehicle(self):
        doc = self.running()
        services.end_trip(doc.name, 1500)
        with self.assertRaises(frappe.PermissionError):
            services.correct_odometer(self.vehicle.name, 1050, "typo")
        frappe.set_user("Administrator")
        for bad in ((1050, " "), (900, "typo"), (1500, "typo"), ("nan", "typo")):
            with self.assertRaises(frappe.ValidationError):
                services.correct_odometer(self.vehicle.name, *bad)
        services.correct_odometer(self.vehicle.name, 1050, "typo <b>")
        doc.reload()
        self.assertEqual((self.last(), doc.end_odometer, doc.distance_km), (1050, 1050, 50))
        self.assertTrue(frappe.db.exists("Comment", {"reference_doctype": "ADM Vehicle",
            "reference_name": self.vehicle.name, "content": ["like", "%from 1500 to 1050%"]}))

    def test_correction_fixes_start_of_running_trip(self):
        doc = self.running(1900)
        frappe.set_user("Administrator")
        services.correct_odometer(self.vehicle.name, 1090, "typo")
        frappe.set_user(self.driver_user)
        services.end_trip(doc.name, 1100)
        doc.reload()
        self.assertEqual((self.last(), doc.distance_km), (1100, 10))


class TestNotices(ReviewCase):
    def test_car_notices_do_not_depend_on_the_phone(self):
        doc = self.new_trip()
        frappe.set_user(self.requester_user)
        services.request_trip(doc.name)
        self.assertEqual(self.subjects(doc, self.manager), ["Car request awaiting approval"])
        frappe.set_user(self.manager)
        services.assign_trip(doc.name, self.vehicle.name, self.driver.name)
        self.assertEqual(self.subjects(doc, self.driver_user), ["A trip was assigned to you"])
        self.assertEqual(self.subjects(doc, self.requester_user), ["Car request approved"])
        services.cancel_trip(doc.name)
        self.assertEqual(len(self.subjects(doc, self.driver_user)), 2)

    def test_supply_handoffs(self):
        keeper = self.person("keeper", [KEEPER])
        values = self.supply_values()
        with self.acting(self.employee):
            doc = frappe.get_doc("ADM Supply Request", mobile_supplies.submit(*values)["name"])
        self.assertEqual(self.subjects(doc, self.approver), ["Supply request awaiting approval"])
        with self.acting(self.approver):
            consumables.approve_supply_request(doc.name)
        self.assertEqual(self.subjects(doc, keeper), ["Supply request awaiting issue"])
        self.assertEqual(self.subjects(doc, self.employee), ["Supply request approved"])

    def test_general_request_handoffs(self):
        frappe.db.set_single_value("ADM Settings", "enable_v3_requests", 1)
        for name in frappe.get_all("ADM Approval Policy", filters={"company": self.company}, pluck="name"):
            frappe.db.set_value("ADM Approval Policy", name, "enabled", 0)
        frappe.get_doc({"doctype": "ADM Approval Policy", "policy_name": "G " + frappe.generate_hash(length=6),
            "company": self.company, "request_type": "General", "enabled": 1,
            "steps": [{"step_number": 1, "approver_role": APPROVER, "same_department": 1, "same_company": 1}]}).insert()
        with self.acting(self.employee):
            doc = frappe.get_doc({"doctype": "ADM General Service Request", "company": self.company,
                "service_type": "Cleaning", "priority": "Normal", "subject": "Lamp", "description": "Lamp",
                "needed_by": add_days(now_datetime(), 1)}).insert()
            case = general.submit(doc.name)["approval_case"]
        self.assertEqual(self.subjects(doc, self.approver), ["Service request awaiting approval"])
        with self.acting(self.approver):
            approval.decide(case, "Approved")
        self.assertEqual(self.subjects(doc, self.employee), ["Service request approved"])
        self.assertEqual(self.subjects(doc, self.manager), ["Service request awaiting assignment"])


class TestReplays(ReviewCase):
    def test_resent_car_request_returns_the_first(self):
        key = str(uuid4())
        with self.acting(self.employee):
            values = self.trip_values()
            first = mobile_work.request_car(values, key)
            again = mobile_work.request_car(values, key)
            self.assertEqual(first["name"], again["name"])
            with self.assertRaisesRegex(frappe.ValidationError, first["name"]):
                mobile_work.request_car({**values, "purpose": "Another"}, key)
            self.assertNotEqual(mobile_work.request_car(values)["name"], first["name"])
        with self.acting(self.approver), self.assertRaises(frappe.PermissionError):
            mobile_work.request_car(values, key)

    def test_resent_supply_and_errand(self):
        supply, key = self.supply_values(), str(uuid4())
        errand = {"request_type": frappe.get_meta(ERRAND).get_options("request_type").split("\n")[0],
            "purpose": "Papers", "service_location": "Bank", "needed_by": str(add_days(now_datetime(), 1))}
        with self.acting(self.employee):
            self.assertEqual(mobile_supplies.submit(*supply, key)["name"], mobile_supplies.submit(*supply, key)["name"])
            first = mobile_errands.create(errand, key)
            self.assertEqual(first["name"], mobile_errands.create(errand, key)["name"])
            self.assertEqual(frappe.db.get_value(ERRAND, first["name"], "status"), "Pending Approval")
            with self.assertRaises(frappe.ValidationError):
                mobile_errands.create({**errand, "assigned_runner": self.courier}, str(uuid4()))


class TestCompanyIsolation(ReviewCase):
    def test_operational_records_stay_in_the_employee_company(self):
        other = self.second_company()
        coordinator = self.person("coordinator", ["Administration Coordinator", KEEPER, "Administration Auditor"])
        for doctype in ("ADM Stock Count", "ADM Custody Handover", "ADM Vehicle Document",
                        "ADM Vehicle Incident", "ADM Meeting Checkin"):
            rows = {}
            for company in (self.company, other):
                name = frappe.generate_hash(length=10)
                frappe.db.sql(f"INSERT INTO `tab{doctype}` (name, creation, modified, owner, docstatus, company) "
                              "VALUES (%s, NOW(), NOW(), 'Administrator', 0, %s)", (name, company))
                rows[company] = name
            with self.acting(coordinator):
                if not frappe.has_permission(doctype, "read"):
                    continue
                seen = frappe.get_list(doctype, pluck="name", limit_page_length=0)
                self.assertIn(rows[self.company], seen, doctype)
                self.assertNotIn(rows[other], seen, doctype)
                self.assertFalse(frappe.get_doc(doctype, rows[other]).has_permission("read"), doctype)
                self.assertTrue(frappe.get_doc(doctype, rows[self.company]).has_permission("read"), doctype)

    def test_trip_company_must_be_the_requester_company(self):
        self.company, own = self.second_company(), self.company
        self.requester_user = self.employee
        with self.assertRaisesRegex(frappe.PermissionError, "company"):
            self.new_trip()
        self.company = own
        self.assertTrue(self.new_trip().name)
