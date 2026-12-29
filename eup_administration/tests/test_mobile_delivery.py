"""Request replay under concurrency, and Firebase push. Requires a disposable test-/staging- site."""
import threading
from contextlib import contextmanager
from types import SimpleNamespace
from unittest.mock import patch
from uuid import uuid4

import frappe
from frappe.utils import add_days, add_to_date, now_datetime

from eup_administration import handoffs, mobile_errands, mobile_push, mobile_work, submissions
from eup_administration.tests.test_priority_fixes import ERRAND, PriorityFixCase

TRIP = "ADM Trip"
CLAIM = "ADM Submission Claim"
DEVICE = "ADM Push Device"


class MobileCase(PriorityFixCase):
    def trip_values(self, purpose="Visit"):
        start = add_days(now_datetime().replace(microsecond=0), 2)
        return {"purpose": purpose, "origin": "Office", "destination": "Bank", "passenger_count": 1,
                "planned_start": str(start), "planned_end": str(add_to_date(start, hours=2))}


class TestSimultaneousSubmissions(MobileCase):
    PHONES = 5

    def setUp(self):
        super().setUp()
        self.values = self.trip_values()
        self.key = str(uuid4())
        frappe.db.commit()  # The other connections must see the requester.
        self.addCleanup(self.remove)

    def remove(self):
        frappe.db.rollback()
        for doctype in (TRIP, ERRAND):
            for name in frappe.get_all(doctype, filters={"requested_by": self.employee}, pluck="name"):
                for table, field in (("Notification Log", "document_name"), ("ADM Request Event", "reference_name"),
                                     ("ADM Request Registry", "reference_name"), ("Comment", "reference_name")):
                    frappe.db.delete(table, {field: name})
                frappe.db.delete(doctype, {"name": name})
        frappe.db.delete(CLAIM, {"owner": self.employee})
        frappe.db.commit()

    def together(self, send):
        """Run send(index) on separate connections, each with a snapshot older than every claim."""
        site, sites_path, user = frappe.local.site, frappe.local.sites_path, self.employee
        gate, results = threading.Barrier(self.PHONES), [None] * self.PHONES

        def phone(index):
            try:
                frappe.init(site, sites_path=sites_path)
                frappe.connect()
                # Strict isolation, the default since MariaDB 11.6, answers the losers with a
                # retryable error instead of the saved request. Test the common path here.
                if frappe.db.sql("SHOW VARIABLES LIKE 'innodb_snapshot_isolation'"):
                    frappe.db.sql("SET SESSION innodb_snapshot_isolation=0")
                    frappe.db.commit()
                frappe.set_user(user)
                frappe.db.count(TRIP)
                gate.wait(20)
                results[index] = send(index)
                frappe.db.commit()
            except Exception as error:
                frappe.db.rollback()
                results[index] = error
            finally:
                frappe.destroy()

        threads = [threading.Thread(target=phone, args=(index,)) for index in range(self.PHONES)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(60)
        self.assertFalse(any(thread.is_alive() for thread in threads))
        frappe.db.rollback()
        return results

    def saved(self, doctype=TRIP):
        return frappe.get_all(doctype, filters={"requested_by": self.employee}, pluck="name")

    def test_identical_copies_save_one_request_and_all_receive_it(self):
        results = self.together(lambda index: mobile_work.request_car(self.values, self.key))
        self.assertEqual([r for r in results if isinstance(r, Exception)], [])
        self.assertEqual({r["name"] for r in results}, set(self.saved()))
        self.assertEqual(len(self.saved()), 1)
        self.assertEqual(sum(not r.get("already_saved") for r in results), 1)

    def test_identical_errands_save_one_submitted_errand(self):
        values = {"request_type": "Bank", "purpose": "Papers", "service_location": "Bank",
                  "needed_by": self.values["planned_start"]}
        results = self.together(lambda index: mobile_errands.create(values, self.key))
        self.assertEqual([r for r in results if isinstance(r, Exception)], [])
        self.assertEqual(len(self.saved(ERRAND)), 1)
        self.assertEqual(frappe.db.get_value(ERRAND, self.saved(ERRAND)[0], "status"), "Pending Approval")

    def test_different_details_under_one_id_save_only_the_first(self):
        results = self.together(lambda index: mobile_work.request_car(self.trip_values(f"Visit {index}"), self.key))
        refused = [r for r in results if isinstance(r, Exception)]
        self.assertEqual(len(refused), self.PHONES - 1)
        self.assertEqual(len(self.saved()), 1)
        for error in refused:
            self.assertIn(self.saved()[0], str(error))

    def test_separate_forms_are_all_saved(self):
        results = self.together(lambda index: mobile_work.request_car(self.values, str(uuid4())))
        self.assertEqual([r for r in results if isinstance(r, Exception)], [])
        self.assertEqual(len(self.saved()), self.PHONES)


class TestSubmissionClaims(MobileCase):
    def test_refused_request_frees_its_id(self):
        key = str(uuid4())
        with self.acting(self.employee):
            frappe.db.savepoint("adm_refused")
            with self.assertRaises(frappe.ValidationError):
                mobile_work.request_car({**self.trip_values(), "passenger_count": 0}, key)
            frappe.db.rollback(save_point="adm_refused")
            self.assertFalse(frappe.db.exists(CLAIM, f"{TRIP}:{key}"))
            self.assertFalse(mobile_work.request_car(self.trip_values(), key).get("already_saved"))

    def test_another_user_cannot_use_or_read_the_id(self):
        key, values = str(uuid4()), self.trip_values()
        with self.acting(self.employee):
            name = mobile_work.request_car(values, key)["name"]
        with self.acting(self.person("other", ["Administration User"])):
            with self.assertRaises(frappe.PermissionError) as refused:
                mobile_work.request_car(values, key)
            self.assertNotIn(name, str(refused.exception))
            self.assertFalse(frappe.has_permission(CLAIM, "read"))

    def test_request_saved_before_the_claims_table_is_still_recognised(self):
        key, values = str(uuid4()), self.trip_values()
        with self.acting(self.employee):
            name = mobile_work.request_car(values, key)["name"]
            frappe.db.delete(CLAIM, {"name": f"{TRIP}:{key}"})
            self.assertEqual(mobile_work.request_car(values, key)["name"], name)
            self.assertEqual(frappe.db.get_value(CLAIM, f"{TRIP}:{key}", "request_name"), name)
            with self.assertRaisesRegex(frappe.ValidationError, name):
                mobile_work.request_car({**values, "purpose": "Another"}, key)

    def test_bad_ids_and_types_are_refused(self):
        with self.acting(self.employee), self.assertRaises(frappe.ValidationError):
            mobile_work.request_car(self.trip_values(), "%")
        with self.assertRaises(frappe.ValidationError):
            submissions.once("User", str(uuid4()), {}, lambda token: self.fail("must not create"))


class FakeFirebase:
    """Stands in for the authorized session so that nothing leaves the test site."""

    def __init__(self):
        self.sent, self.fail, self.urls = [], {}, []

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.close()

    def close(self):
        pass

    def post(self, url, json, timeout):
        message = json["message"]
        self.urls.append(url)
        failure = self.fail.get(message["token"])
        if isinstance(failure, Exception):
            raise failure
        if failure:
            code, detail = failure
            return SimpleNamespace(status_code=code, json=lambda: {"error": {"details": [{"errorCode": detail}]}})
        self.sent.append(message)
        return SimpleNamespace(status_code=200)


class TestFirebasePush(MobileCase):
    def setUp(self):
        super().setUp()
        self.addCleanup(frappe.conf.pop, "adm_fcm_project_id", None)
        frappe.conf.adm_fcm_project_id = "test-project"
        self.firebase = FakeFirebase()
        with self.acting(self.employee):
            self.trip = frappe.get_doc(TRIP, mobile_work.request_car(self.trip_values())["name"])

    @contextmanager
    def installed(self):
        with patch.object(mobile_push, "_session", lambda: self.firebase), patch.object(frappe, "enqueue") as enqueue:
            yield enqueue

    def register(self, user, token, binding="a" * 32):
        with self.acting(user):
            return mobile_push.register(token, binding)

    def notice(self):
        return frappe.get_doc({"doctype": "Notification Log", "for_user": self.employee, "type": "Alert",
            "app": "eup_administration", "document_type": TRIP, "document_name": self.trip.name,
            "subject": "Secret subject"}).insert(ignore_permissions=True).name

    def test_each_notice_is_queued_once_after_commit(self):
        with self.installed() as enqueue:
            handoffs.notify(self.trip, [self.employee], "Car request approved")
            self.assertEqual(enqueue.call_count, 1)
            self.assertTrue(enqueue.call_args.kwargs["enqueue_after_commit"])
            self.notice()
            self.assertEqual(enqueue.call_count, 2)
            frappe.get_doc({"doctype": "Notification Log", "for_user": self.employee, "type": "Alert",
                            "subject": "Another app"}).insert(ignore_permissions=True)
            self.assertEqual(enqueue.call_count, 2)

    def test_push_reaches_only_the_recipient_and_reveals_nothing(self):
        other = self.person("other", ["Administration User"])
        with self.installed():
            self.register(self.employee, "e" * 40)
            self.register(other, "o" * 40)
            mobile_push.send_notice(self.notice())
        self.assertEqual([m["token"] for m in self.firebase.sent], ["e" * 40])
        self.assertEqual(self.firebase.sent[0]["data"], {"kind": "administration_notice", "binding": "a" * 32})
        self.assertEqual(self.firebase.urls, ["https://fcm.googleapis.com/v1/projects/test-project/messages:send"])

    def test_phone_handed_to_another_user_stops_serving_the_first(self):
        other = self.person("other", ["Administration User"])
        with self.installed():
            self.register(self.employee, "e" * 40)
            self.register(other, "e" * 40, "b" * 32)
            mobile_push.send_notice(self.notice())
        self.assertEqual(self.firebase.sent, [])
        self.assertEqual(frappe.db.count(DEVICE, {"registration_token": "e" * 40}), 1)

    def test_signed_out_expired_read_and_disabled_receive_nothing(self):
        other = self.person("other", ["Administration User"])
        with self.installed():
            self.register(self.employee, "e" * 40)
            with self.acting(other):
                mobile_push.unregister("a" * 32)  # Another account's binding is not theirs to remove.
            self.assertTrue(frappe.db.exists(DEVICE, {"account": self.employee}))
            read = self.notice()
            frappe.db.set_value("Notification Log", read, "read", 1)
            mobile_push.send_notice(read)
            notice = self.notice()
            frappe.db.set_value("User", self.employee, "enabled", 0)
            mobile_push.send_notice(notice)
            frappe.db.set_value("User", self.employee, "enabled", 1)
            frappe.db.set_value(DEVICE, {"account": self.employee}, "valid_until", add_days(now_datetime(), -1))
            mobile_push.send_notice(notice)
            with self.acting(self.employee):
                mobile_push.unregister("a" * 32)
            self.assertFalse(frappe.db.exists(DEVICE, {"account": self.employee}))
        self.assertEqual(self.firebase.sent, [])

    def test_one_failing_phone_does_not_block_the_next_and_dead_tokens_go(self):
        with self.installed():
            for token, binding in (("d", "d"), ("x", "c"), ("n", "f"), ("g", "e")):
                self.register(self.employee, token * 40, binding * 32)
            self.firebase.fail = {"d" * 40: (404, "UNREGISTERED"), "x" * 40: RuntimeError("x" * 40),
                                  "n" * 40: (404, "NOT_FOUND")}
            with patch.object(frappe, "logger") as logger:
                mobile_push.send_notice(self.notice())
        self.assertEqual([m["token"] for m in self.firebase.sent], ["g" * 40])
        self.assertEqual(set(frappe.get_all(DEVICE, filters={"account": self.employee}, pluck="registration_token")),
                         {"x" * 40, "n" * 40, "g" * 40})
        self.assertNotIn("x" * 40, str(logger.mock_calls))

    def test_bad_server_key_is_reported_once_and_notices_still_arrive(self):
        frappe.cache.delete_value("eup_push_credentials_failed")
        self.addCleanup(frappe.cache.delete_value, "eup_push_credentials_failed")
        self.addCleanup(frappe.conf.pop, "adm_fcm_credentials", None)
        frappe.conf.adm_fcm_credentials = "/nonexistent/key.json"
        with self.installed():
            self.register(self.employee, "e" * 40)
        with patch.object(frappe, "enqueue"), patch.object(frappe, "log_error") as log:
            for _ in range(2):
                mobile_push.send_notice(self.notice())
            self.assertEqual(log.call_count, 1)
            self.assertNotIn("/nonexistent", str(log.mock_calls))
            self.assertIn("FileNotFoundError", mobile_push.check_setup())
        self.assertEqual(frappe.db.count("Notification Log", {"document_name": self.trip.name,
                                                               "for_user": self.employee, "subject": "Secret subject"}), 2)

    def test_the_key_must_belong_to_the_configured_project(self):
        self.addCleanup(frappe.conf.pop, "adm_fcm_credentials", None)
        frappe.conf.adm_fcm_credentials = "key.json"
        key = SimpleNamespace(project_id="other-project", refresh=lambda request: self.fail("must not contact Google"))
        with patch("google.oauth2.service_account.Credentials.from_service_account_file", return_value=key):
            with self.assertRaises(ValueError):
                mobile_push._session()

    def test_check_setup_counts_registered_phones(self):
        with self.installed():
            self.register(self.employee, "e" * 40)
            self.assertIn("Ready", mobile_push.check_setup())

    def test_push_is_silent_until_configured_and_rejects_bad_input(self):
        with self.installed() as enqueue:
            for token, binding in (("short", "a" * 32), ("e" * 40, "A" * 32), ({"a": 1}, "a" * 32)):
                with self.assertRaises(frappe.ValidationError):
                    self.register(self.employee, token, binding)
            with self.assertRaises(frappe.PermissionError):
                self.register("Guest", "e" * 40)
            frappe.conf.pop("adm_fcm_project_id")
            self.notice()
            enqueue.assert_not_called()
            self.assertEqual(self.register(self.employee, "e" * 40), {"enabled": False})
            self.assertIn("off", mobile_push.check_setup())
