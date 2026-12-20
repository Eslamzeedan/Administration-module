import json
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import runpy
import sys

APP = Path(__file__).resolve().parents[1] / "eup_administration"
PAGES = APP / "eup_administration" / "page"
OLD = "administration-v3"
NEW = "administration-overview"


def page(route):
    key = route.replace("-", "_")
    return json.loads((PAGES / key / (key + ".json")).read_text(encoding="utf-8"))


class OverviewTests(unittest.TestCase):
    def test_page_roles_and_titles(self):
        legacy, current = page(OLD), page(NEW)
        self.assertEqual(legacy["roles"], current["roles"])
        self.assertTrue(current["roles"])
        for definition in (legacy, current):
            self.assertEqual(definition["title"], "EuP Administration")
        self.assertEqual(current["page_name"], NEW)

    def test_sidebar_and_legacy_route(self):
        menu = json.loads((APP / "workspace_sidebar/eup_administration.json").read_text())
        links = [item.get("link_to") for item in menu["items"]]
        self.assertEqual(links.count(NEW), 1)
        self.assertNotIn(OLD, links)
        redirect = (PAGES / "administration_v3/administration_v3.js").read_text()
        self.assertIn('frappe.set_route("administration-overview")', redirect)

    def test_android_catalog_keeps_single_compatible_entry(self):
        for allowed in (True, False):
            mock = SimpleNamespace(
                whitelist=lambda **kwargs: lambda func: func,
                get_all=lambda kind, **kwargs: [NEW, OLD] if kind == "Page" else [],
                get_doc=lambda *args: SimpleNamespace(is_permitted=lambda: allowed),
            )
            with patch.dict(sys.modules, {"frappe": mock, "frappe.utils": SimpleNamespace(cint=int)}):
                catalog = runpy.run_path(str(APP / "mobile_catalog.py"))["catalog"]
                self.assertEqual([x["name"] for x in catalog()], [OLD] if allowed else [])
