"""Phone handover and the errand cost report. Requires a disposable test-/staging- site."""
import frappe

from eup_administration import mobile_errands, runner
from eup_administration.eup_administration.report.adm_errand_costs import adm_errand_costs
from eup_administration.patches.v4_2 import set_ride_runner
from eup_administration.tests.test_priority_fixes import ERRAND, MANAGER
from eup_administration.tests.test_review_fixes import ReviewCase


class FollowUpCase(ReviewCase):
    def setUp(self):
        super().setUp()
        self.second = self.person("second", ["Administration Runner"])

    def assigned(self, courier=None):
        name = self.errand()
        with self.acting(self.approver):
            runner.approve_request(name)
        with self.acting(self.manager):
            runner.assign_runner(name, courier or self.courier)
        return name

    def ride(self, name, courier, fare, day="2026-03-10"):
        with self.acting(courier):
            runner.add_careem_ride(name, "Office", "Bank", day + " 10:00:00", fare, self.private_upload(courier).file_url)

    def complete(self, name, courier, started, completed, needed):
        proof = self.private_upload(courier).file_url
        with self.acting(courier):
            runner.complete_errand(name, proof, "Done")
        frappe.db.set_value(ERRAND, name, {"started_at": started, "completed_at": completed, "needed_by": needed})


class TestPhoneFollowUp(FollowUpCase):
    def listed(self):
        """Every page of the manager's list, by errand."""
        found, offset, more = [], 0, True
        while more:
            page = mobile_errands.running(offset)
            found, offset, more = found + page["rows"], offset + 20, page["more"]
        self.assertEqual(len(found), len({r["name"] for r in found}))
        return {r["name"]: r for r in found}

    def test_running_list_is_for_managers(self):
        name, waiting = self.assigned(), self.errand()
        with self.acting(self.manager):
            rows = self.listed()
            self.assertEqual(rows[name]["runner_name"], "courier")
            self.assertFalse(rows[name]["overdue"])
            self.assertNotIn(waiting, rows)
            self.assertTrue(mobile_errands.my_errands()["dispatcher"])
        for user in (self.courier, self.employee, self.approver):
            with self.acting(user):
                self.assertEqual(mobile_errands.running()["rows"], [])
                self.assertFalse(mobile_errands.my_errands()["dispatcher"])
                with self.assertRaises(frappe.PermissionError):
                    mobile_errands.reassign_options(name)

    def test_running_list_pages_without_gaps(self):
        names = {self.assigned() for _ in range(22)}
        with self.acting(self.manager):
            self.assertEqual(len(mobile_errands.running()["rows"]), 20)
            self.assertTrue(mobile_errands.running()["more"])
            self.assertLessEqual(names, set(self.listed()))

    def test_running_list_follows_department_scope(self):
        name = self.assigned()
        outsider = self.person("outsider", [MANAGER], self.other_department)
        with self.routed():
            with self.acting(outsider):
                self.assertNotIn(name, self.listed())
                with self.assertRaises(frappe.PermissionError):
                    mobile_errands.reassign_options(name)
            with self.acting(self.manager):
                self.assertIn(name, self.listed())

    def test_handover_offers_only_other_eligible_runners(self):
        name = self.assigned()
        idle = self.person("idle", ["Administration Runner"])
        frappe.db.set_value("User", idle, "enabled", 0)
        with self.acting(self.manager):
            options = [r.name for r in mobile_errands.reassign_options(name)]
            self.assertIn(self.second, options)
            self.assertFalse({self.courier, self.employee, idle} & set(options))
            runner.reassign_runner(name, self.second, "Sick")
            self.assertNotIn(self.second, [r.name for r in mobile_errands.reassign_options(name)])
            runner.cancel_request(name)
            with self.assertRaises(frappe.PermissionError):
                mobile_errands.reassign_options(name)

    def test_reason_given_before_start_is_kept(self):
        kept, blank = self.assigned(), self.assigned()
        with self.acting(self.manager):
            runner.cancel_request(kept, "Not needed")
            runner.cancel_request(blank, "  ")
        self.assertTrue(frappe.db.exists("Comment", {"reference_name": kept, "content": "Cancelled: Not needed"}))
        self.assertFalse(frappe.db.exists("Comment", {"reference_name": blank, "content": ["like", "Cancelled%"],
                                                      "comment_type": "Info"}))


class TestErrandCosts(FollowUpCase):
    def setUp(self):
        super().setUp()
        # Finished by the second runner after a handover: 2 hours, on time, rides by both.
        self.moved = self.assigned()
        with self.acting(self.courier):
            runner.start_errand(self.moved)
        self.ride(self.moved, self.courier, 40)
        with self.acting(self.manager):
            runner.reassign_runner(self.moved, self.second, "Sick")
        with self.acting(self.second):
            runner.start_errand(self.moved)
        self.ride(self.moved, self.second, 60, "2026-04-01")
        self.ride(self.moved, self.second, 10)
        self.complete(self.moved, self.second, "2026-03-10 09:00:00", "2026-03-10 11:00:00", "2026-03-10 12:00:00")
        # On foot, 4 hours, late.
        self.walked = self.assigned(self.second)
        with self.acting(self.second):
            runner.start_errand(self.walked)
        self.complete(self.walked, self.second, "2026-03-31 19:59:00", "2026-03-31 23:59:00", "2026-03-31 12:00:00")
        # Cancelled after a paid ride.
        self.dropped = self.assigned()
        with self.acting(self.courier):
            runner.start_errand(self.dropped)
        self.ride(self.dropped, self.courier, 25, "2026-03-31")
        with self.acting(self.manager):
            runner.cancel_request(self.dropped, "Closed")

    def report(self, user=None, **filters):
        filters = {"from_date": "2026-03-01", "to_date": "2026-04-30", "department": self.department, **filters}
        with self.acting(user or self.manager):
            return adm_errand_costs.execute(filters)

    def test_costs_follow_the_rider_and_times_the_finisher(self):
        columns, data, _, _, cards = self.report(group_by="Runner")
        rows = {r["runner"]: r for r in data}
        self.assertEqual(set(rows), {self.courier, self.second})
        first, second = rows[self.courier], rows[self.second]
        self.assertEqual((first["completed"], first["rides"], first["careem_cost"], first["average_hours"]), (0, 2, 65, None))
        self.assertEqual((second["completed"], second["rides"], second["careem_cost"]), (2, 2, 70))
        self.assertEqual((second["average_hours"], second["late"], second["without_careem"]), (3, 1, 1))
        self.assertEqual(second["average_fare"], 35)
        self.assertEqual(cards[-1]["value"], 135)
        self.assertNotIn("month", [c["fieldname"] for c in columns])

    def test_months_split_at_midnight_and_default_groups_by_all(self):
        rows = {r["month"]: r for r in self.report(group_by="Month")[1]}
        self.assertEqual({m: (r["completed"], r["careem_cost"]) for m, r in rows.items()},
                         {"2026-03": (2, 75), "2026-04": (0, 60)})
        self.assertEqual(self.report(group_by="Month", to_date="2026-03-31")[1][0]["completed"], 2)
        self.assertEqual({(r["month"], r["department"], r["runner"]) for r in self.report()[1]},
            {("2026-03", self.department, self.courier), ("2026-03", self.department, self.second),
             ("2026-04", self.department, self.second)})

    def test_filters_and_access(self):
        self.assertEqual([r["careem_cost"] for r in self.report(group_by="Department", runner=self.courier)[1]], [65])
        self.assertEqual(self.report(department=self.other_department)[1], [])
        with self.assertRaises(frappe.ValidationError):
            self.report(group_by="Nothing")
        report = frappe.get_doc("Report", "ADM Errand Costs")
        for user, allowed in ((self.manager, True), (self.employee, False), (self.courier, False), (self.approver, False)):
            with self.acting(user):
                self.assertEqual(bool(report.is_permitted()), allowed)

    def test_earlier_rides_get_the_runner_who_uploaded_the_receipt(self):
        rides = frappe.get_all("ADM Careem Ride", filters={"parent": self.moved}, fields=["name", "runner"])
        expected = {r.name: r.runner for r in rides}
        self.assertEqual(set(expected.values()), {self.courier, self.second})
        for name in expected:
            frappe.db.set_value("ADM Careem Ride", name, "runner", None)
        set_ride_runner.execute()
        self.assertEqual({n: frappe.db.get_value("ADM Careem Ride", n, "runner") for n in expected}, expected)
