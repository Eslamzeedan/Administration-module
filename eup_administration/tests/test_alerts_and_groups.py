"""Release 4.3.0: expiry alerts, daily summary, grouped errands and late phone steps.

Requires a disposable test-/staging- site.
"""
import base64
from hashlib import sha256
from io import BytesIO
from unittest.mock import patch

import frappe
from frappe.utils import add_days, add_to_date, get_datetime, getdate, now_datetime
from PIL import Image

from eup_administration import alerts, errand_areas, errand_groups, install, mobile_errands, mobile_execution, runner
from eup_administration.eup_administration.report.adm_daily_summary import adm_daily_summary
from eup_administration.tests.test_errand_follow_up import FollowUpCase
from eup_administration.tests.test_priority_fixes import ERRAND, MANAGER

VEHICLE, DOCUMENT, CONTRACT, DRIVER = "ADM Vehicle", "ADM Vehicle Document", "ADM Contract Register", "ADM Driver"


class AlertCase(FollowUpCase):
    def notices(self, name, user=None):
        return frappe.get_all("Notification Log", filters={"document_name": name, "for_user": user or self.manager},
                              pluck="subject", order_by="creation asc")

    def expire(self, days, field="license_expiry"):
        frappe.db.set_value(VEHICLE, self.vehicle.name, field, add_days(getdate(), days))

    def contract(self, days, notice=0, **values):
        with self.acting(self.manager):
            return frappe.get_doc({"doctype": CONTRACT, "subject": "Cleaning", "counterparty": "Nile " + self.vehicle.name,
                "company": self.company, "starts_on": "2020-01-01", "expires_on": add_days(getdate(), days),
                "notice_days": notice, **values}).insert().name


class TestExpiryAlerts(AlertCase):
    def test_each_reminder_point_rings_once(self):
        for days, total in ((31, 0), (30, 1), (29, 1), (8, 1), (7, 2), (1, 3), (0, 3)):
            # The due date is fixed; time passes.
            with patch.object(alerts, "getdate", side_effect=lambda v=None, d=days: getdate(v) if v else add_days(self.due, -d)):
                self.due = getdate("2031-05-20")
                frappe.db.set_value(VEHICLE, self.vehicle.name, "license_expiry", self.due)
                alerts.send_expiry_alerts()
                alerts.send_expiry_alerts()
            self.assertEqual(len(self.notices(self.vehicle.name)), total, days)
        self.assertIn(self.vehicle.name, self.notices(self.vehicle.name)[0])

    def test_expired_rings_once_and_old_expiry_never(self):
        self.expire(-3)
        self.expire(-31, "insurance_expiry")
        alerts.send_expiry_alerts()
        alerts.send_expiry_alerts()
        self.assertEqual(len(self.notices(self.vehicle.name)), 1)
        self.assertIn("منته", self.notices(self.vehicle.name)[0])
        with self.acting(self.manager):
            items = {r["item"] for r in alerts.digest()["expiring"] if r["name"] == self.vehicle.name}
        self.assertEqual(items, {"Vehicle License", "Insurance"})

    def test_renewal_starts_a_new_cycle(self):
        self.expire(5)
        alerts.send_expiry_alerts()
        self.expire(6)
        alerts.send_expiry_alerts()
        self.assertEqual(len(self.notices(self.vehicle.name)), 2)

    def test_replaced_documents_and_retired_vehicles_stay_quiet(self):
        def document(days, kind="Inspection"):
            return frappe.get_doc({"doctype": DOCUMENT, "vehicle": self.vehicle.name, "company": self.company,
                "document_type": kind, "expiry_date": add_days(getdate(), days)}).insert().name
        old, new = document(3), document(200)
        self.expire(4)
        same = document(4, "Vehicle License")
        alerts.send_expiry_alerts()
        for name in (old, new, same):
            self.assertEqual(self.notices(name), [])
        self.assertEqual(len(self.notices(self.vehicle.name)), 1)
        frappe.db.set_value(VEHICLE, self.vehicle.name, "status", "Out of Service")
        self.assertFalse([r for r in alerts.expiring(alerts._everything) if r.subject == self.vehicle.name])

    def test_contract_uses_its_own_notice_and_only_the_latest_term(self):
        early, normal = self.contract(80, 90, subject="Lifts"), self.contract(80, subject="Water")
        old, renewed = self.contract(5), self.contract(300)
        alerts.send_expiry_alerts()
        self.assertEqual(len(self.notices(early)), 1)
        for name in (normal, old, renewed):
            self.assertEqual(self.notices(name), [])

    def test_driver_is_told_about_their_own_licence_only(self):
        frappe.db.set_value(DRIVER, self.driver.name, "license_expiry", add_days(getdate(), 2))
        self.expire(2)
        alerts.send_expiry_alerts()
        self.assertEqual(len(self.notices(self.driver.name, self.driver_user)), 1)
        self.assertEqual(len(self.notices(self.driver.name)), 1)
        self.assertEqual(self.notices(self.vehicle.name, self.driver_user), [])

    def test_maintenance_due_unless_a_visit_is_planned(self):
        def visit(status, due=None):
            doc = frappe.get_doc({"doctype": "ADM Maintenance", "vehicle": self.vehicle.name, "company": self.company,
                "subject": "Oil", "starts_at": now_datetime(), "ends_at": add_to_date(now_datetime(), hours=1), "status": status,
                "name": frappe.generate_hash(length=10), "completed_at": now_datetime() if due else None, "next_due_date": due})
            doc.db_insert()
            return doc.name
        name = visit("Completed", add_days(getdate(), 6))
        self.assertIn(name, [r.name for r in alerts.expiring(alerts._everything)])
        visit("Scheduled")
        self.assertNotIn(name, [r.name for r in alerts.expiring(alerts._everything)])

    def test_one_broken_record_does_not_stop_the_others(self):
        self.expire(2)
        self.contract(2)
        real = alerts._readers
        with patch.object(alerts, "_readers", side_effect=lambda doc: 1 / 0 if doc.doctype == CONTRACT else real(doc)):
            alerts.send_expiry_alerts()
        self.assertEqual(len(self.notices(self.vehicle.name)), 1)

    def test_hour_and_switches(self):
        with patch.object(alerts, "send_expiry_alerts") as expiry, patch.object(alerts, "send_digests") as summary:
            values = {"alert_hour": 8, "enable_expiry_alerts": 1, "enable_daily_digest": 0}
            with patch.object(alerts, "setting", side_effect=values.get):
                with patch.object(alerts, "now_datetime", return_value=get_datetime("2026-12-28 07:59:00")):
                    alerts.run()
                expiry.assert_not_called()
                with patch.object(alerts, "now_datetime", return_value=get_datetime("2026-12-28 08:00:00")):
                    alerts.run()
            expiry.assert_called_once()
            summary.assert_not_called()

    def test_an_update_turns_alerts_on_but_keeps_a_later_choice(self):
        frappe.db.delete("Singles", {"doctype": "ADM Settings", "field": ["in", list(install.ALERT_SETTINGS)]})
        frappe.db.set_single_value("ADM Settings", "enable_daily_digest", 0)
        install.ensure_alert_settings()
        self.assertEqual([alerts.setting(f) for f in install.ALERT_SETTINGS], [1, 30, 0, 8])


class TestDailySummary(AlertCase):
    def test_summary_counts_open_work_once_a_day(self):
        late, waiting = self.assigned(), self.errand()
        frappe.db.set_value(ERRAND, late, "needed_by", add_days(now_datetime(), -1))
        with self.acting(self.courier):
            runner.start_errand(late)
        self.ride(late, self.courier, 45, str(add_days(getdate(), -1)))
        with self.acting(self.manager):
            data = alerts.today()
            _, rows, _, _, cards = adm_daily_summary.execute()
        self.assertIn(late, [r["name"] for r in data["late"]])
        self.assertNotIn(late, [r["name"] for r in data["waiting"]])
        self.assertIn(waiting, [r["name"] for r in data["waiting"]])
        self.assertGreaterEqual(data["careem_yesterday"][0]["cost"], 45)
        self.assertEqual(len(rows), sum(len(data[k]) for k in ("late", "waiting", "expiring")))
        self.assertEqual(cards[0]["value"], len(data["late"]))
        alerts.send_digests()
        alerts.send_digests()
        notices = frappe.get_all("Notification Log", filters={"for_user": self.manager, "document_name": alerts.REPORT},
                                 fields=["subject", "document_type", "link"])
        self.assertEqual(len(notices), 1)
        self.assertIn("كريم أمس", notices[0].subject)
        self.assertEqual(frappe.session.user, "Administrator")

    def test_quiet_day_sends_nothing(self):
        empty = {key: [] for key in ("late", "waiting", "expiring", "careem_yesterday", "careem_month")}
        with patch.object(alerts, "digest", return_value=empty):
            alerts.send_digests()
        self.assertEqual(self.notices(alerts.REPORT), [])

    def test_only_managers_read_it_and_scope_applies(self):
        name = self.errand()
        for user in (self.employee, self.courier, self.approver):
            with self.acting(user), self.assertRaises(frappe.PermissionError):
                alerts.today()
        outsider = self.person("outsider", [MANAGER], self.other_department)
        with self.routed(), self.acting(outsider):
            self.assertNotIn(name, [r["name"] for r in alerts.today()["waiting"]])


class TestAreas(AlertCase):
    AREAS = [(n, [errand_areas.words(w) for w in [n, *a.splitlines()]]) for n, a in errand_areas.STARTING_AREAS.items()]

    def test_locations_as_people_write_them(self):
        for text, area in {
            "بنك مصر فرع المعادى": "المعادي", "شارع ٩ بالمعادي": "المعادي", "Maadi, street 9": "المعادي",
            "مدينه نصر - عباس العقاد": "مدينة نصر", "الحي السابع، مَدِينَة نَصْر": "مدينة نصر",
            "المهندسين، الجيزة": "المهندسين", "٦ اكتوبر الحي المتميز": "السادس من أكتوبر",
            "شبرا الخيمة": "شبرا الخيمة", "شارع التحرير الدقي": "الدقي",
            "بنك فيصل الإسلامي": None, "من المعادي إلى الزمالك": None, "البنك": None, "": None,
        }.items():
            self.assertEqual(errand_areas.recognise(text, self.AREAS), area, text)

    def test_starting_list_is_added_once_and_valid(self):
        frappe.db.delete(errand_areas.AREA)
        errand_areas.add_starting_areas()
        self.assertEqual(frappe.db.count(errand_areas.AREA), len(errand_areas.STARTING_AREAS))
        frappe.delete_doc(errand_areas.AREA, "الدقي")
        errand_areas.add_starting_areas()
        self.assertFalse(frappe.db.exists(errand_areas.AREA, "الدقي"))

    def test_single_letter_spelling_is_refused(self):
        with self.assertRaises(frappe.ValidationError):
            frappe.get_doc({"doctype": errand_areas.AREA, "area_name": "Test " + frappe.generate_hash(length=5), "aliases": "م"}).insert()


class TestGrouping(AlertCase):
    def setUp(self):
        super().setUp()
        self.area = "Area" + frappe.generate_hash(length=6)
        frappe.get_doc({"doctype": errand_areas.AREA, "area_name": self.area, "enabled": 1}).insert()

    def approved(self, place=None, days=1, **values):
        with self.acting(self.employee):
            name = mobile_errands.create({"request_type": "Bank", "purpose": "Papers", "service_location": place or f"Bank, {self.area}",
                "needed_by": str(add_days(now_datetime(), days)), **values})["name"]
        with self.acting(self.approver):
            runner.approve_request(name)
        return name

    def groups(self, area=None):
        with self.acting(self.manager):
            return [g for g in errand_groups.suggestions()["groups"] if g["area"] == (area or self.area)]

    def test_same_area_and_day_are_offered_together(self):
        first, second = self.approved(), self.approved("Post office", service_area=self.area)
        other_day, elsewhere = self.approved(days=3), self.approved("Somewhere")
        late = self.approved()
        frappe.db.set_value(ERRAND, late, "needed_by", add_days(now_datetime(), -2))
        today = self.approved()
        frappe.db.set_value(ERRAND, today, "needed_by", now_datetime())
        found = [{e["name"] for e in g["errands"]} for g in self.groups()]
        self.assertEqual(found, [{late, today}, {first, second}])
        self.assertTrue({self.courier, self.second} <= {r["name"] for r in self.groups()[0]["runners"]})
        self.assertFalse(any({other_day, elsewhere} & names for names in found))

    def test_unknown_area_groups_only_identical_addresses(self):
        place = "Office " + frappe.generate_hash(length=6)
        names = {self.approved(place), self.approved(place.upper() + " ")}
        self.approved(place + " annex")
        groups = [g for g in self.groups(place) + self.groups(place.upper() + " ") + self.groups(place.upper())]
        self.assertEqual({e["name"] for e in groups[0]["errands"]}, names)

    def test_a_runner_already_going_there_comes_first(self):
        going, waiting = self.approved(), self.approved()
        with self.acting(self.manager):
            runner.assign_runner(going, self.second)
        group = self.groups()[0]
        self.assertEqual([e["name"] for e in group["errands"]], [waiting])
        self.assertEqual((group["runners"][0]["name"], group["runners"][0]["going"]), (self.second, 1))
        frappe.db.set_value("User", self.second, "enabled", 0)
        self.assertEqual(self.groups(), [])

    def test_assignment_is_all_or_nothing_and_repeatable(self):
        names = [self.approved(), self.approved()]
        with self.acting(self.manager):
            for _ in range(2):
                self.assertEqual(errand_groups.assign(names, self.courier)["assigned"], sorted(names))
        for name in names:
            self.assertEqual(frappe.db.get_value(ERRAND, name, ["status", "assigned_runner"]), ("Assigned", self.courier))
            self.assertEqual(len(self.notices(name, self.courier)), 1)
        fresh = self.approved()
        with self.acting(self.manager):
            frappe.db.savepoint("adm_group")
            with self.assertRaisesRegex(frappe.ValidationError, names[1]):
                errand_groups.assign([fresh, names[1]], self.second)
            frappe.db.rollback(save_point="adm_group")
        self.assertEqual(frappe.db.get_value(ERRAND, fresh, "status"), "Approved")

    def test_others_cannot_see_or_assign_groups(self):
        names = [self.approved(), self.approved()]
        for user in (self.courier, self.employee, self.approver):
            with self.acting(user):
                self.assertEqual(errand_groups.suggestions(), {"groups": []})
                with self.assertRaises(frappe.PermissionError):
                    errand_groups.assign(names, self.courier)
        outsider = self.person("outsider", [MANAGER], self.other_department)
        with self.routed(), self.acting(outsider):
            self.assertFalse([g for g in errand_groups.suggestions()["groups"] if g["area"] == self.area])
            with self.assertRaises(frappe.PermissionError):
                errand_groups.assign(names, self.courier)
        with self.acting(self.manager), self.assertRaises(frappe.ValidationError):
            errand_groups.assign(names, self.employee)

    def test_runner_sees_the_area(self):
        name = self.approved()
        with self.acting(self.manager):
            errand_groups.assign([name], self.courier)
        with self.acting(self.courier):
            rows = {r["name"]: r for r in mobile_errands.my_errands("upcoming")["rows"]}
        self.assertEqual(rows[name]["area"], self.area)


class TestLateSteps(AlertCase):
    def photo(self):
        out = BytesIO()
        Image.effect_noise((40, 40), 90).convert("RGB").save(out, "JPEG")
        return base64.b64encode(out.getvalue()).decode()

    def comments(self, name):
        return frappe.get_all("Comment", filters={"reference_name": name, "comment_type": "Info",
                                                  "content": ["like", "% on the phone at %"]}, pluck="content")

    def test_offline_steps_keep_their_real_times(self):
        name = self.assigned()
        frappe.db.set_value("ADM Request Event", {"reference_name": name, "new_status": "Assigned"},
                            "occurred_at", add_to_date(now_datetime(), hours=-5))
        with self.acting(self.courier):
            mobile_execution.start(name, 3 * 3600)
            self.assertTrue(mobile_execution.start(name, 3 * 3600)["already_started"])
            photo = self.photo()
            for _ in range(2):
                mobile_execution.evidence(name, "complete", photo, notes="Done", age_seconds=3600)
        doc, now = frappe.get_doc(ERRAND, name), now_datetime()
        self.assertAlmostEqual((now - doc.started_at).total_seconds(), 3 * 3600, delta=60)
        self.assertAlmostEqual((now - doc.completed_at).total_seconds(), 3600, delta=60)
        self.assertEqual(len(self.comments(name)), 2)
        event = frappe.db.get_value("ADM Request Event", {"reference_name": name, "new_status": "Completed"}, "occurred_at")
        self.assertEqual(event, doc.completed_at)

    def test_claimed_times_stay_after_the_assignment(self):
        name = self.assigned()
        with self.acting(self.courier):
            mobile_execution.start(name, 10 ** 12)
            mobile_execution.evidence(name, "complete", self.photo(), notes="Done", age_seconds=9 * 3600)
        doc = frappe.get_doc(ERRAND, name)
        self.assertGreaterEqual(doc.started_at, frappe.db.get_value("ADM Request Event",
            {"reference_name": name, "new_status": "Assigned"}, "occurred_at"))
        self.assertGreaterEqual(doc.completed_at, doc.started_at)

    def test_prompt_and_negative_ages_mean_now(self):
        name = self.assigned()
        with self.acting(self.courier):
            mobile_execution.start(name, -500)
        self.assertLess(abs((now_datetime() - frappe.db.get_value(ERRAND, name, "started_at")).total_seconds()), 60)
        self.assertEqual(self.comments(name), [])

    def test_a_step_for_a_reassigned_errand_is_refused(self):
        name = self.assigned()
        with self.acting(self.manager):
            runner.reassign_runner(name, self.second, "Sick")
        with self.acting(self.courier), self.assertRaises(frappe.PermissionError):
            mobile_execution.start(name, 600)

    def test_the_copy_names_the_receipts_the_server_already_has(self):
        name, photo = self.assigned(), self.photo()
        with self.acting(self.courier):
            mobile_execution.start(name)
            self.assertEqual(mobile_execution.my_tasks()["tasks"][0]["receipts"], [])
            for _ in range(2):
                mobile_execution.evidence(name, "ride", photo, pickup="A", dropoff="B",
                                          ridden_at=str(now_datetime())[:19], fare=40)
            task = mobile_execution.my_tasks()["tasks"][0]
        self.assertEqual(task["receipts"], ["MOB-" + sha256(base64.b64decode(photo)).hexdigest()])
        self.assertEqual((task["rides"], task["total"]), (1, 40))

    def test_offline_copy_holds_only_own_open_errands(self):
        mine, theirs = self.assigned(), self.assigned(self.second)
        with self.acting(self.courier):
            copy = mobile_execution.my_tasks()
        self.assertEqual([t["name"] for t in copy["tasks"]], [mine])
        self.assertTrue(copy["tasks"][0]["assigned"])
        self.assertNotIn(theirs, str(copy))
        with self.acting(self.employee):
            self.assertEqual(mobile_execution.my_tasks(), {"runner": False, "tasks": []})
