"""Opt-in single entry point; preserves legacy records and other apps' navigation."""
import json
from pathlib import Path
import frappe

APP = 'eup_administration'
TITLE = 'EuP Administration'
# What Frappe's desk stores for each icon in a saved layout.
ICON_FIELDS = ['label', 'bg_color', 'link', 'link_type', 'app', 'icon_type', 'parent_icon', 'icon', 'link_to', 'idx',
               'standard', 'logo_url', 'hidden', 'name', 'restrict_removal', 'icon_image']


def refresh_standard_icons():
    # Only replace the old default on this app's own records.
    for doctype, field in (("Desktop Icon", "icon"), ("Workspace Sidebar", "header_icon")):
        filters = {"app": APP, "standard": 1, "name": ["in", [TITLE, TITLE + " v3"]], field: "building-2"}
        for name in frappe.get_all(doctype, filters=filters, pluck="name"):
            frappe.db.set_value(doctype, name, field, "briefcase-business", update_modified=False)


def configure():
    if not frappe.conf.get('adm_single_navigation'):
        return
    root = Path(__file__).resolve().parent
    for doctype, folder in [('Workspace Sidebar', 'workspace_sidebar'), ('Desktop Icon', 'desktop_icon')]:
        if frappe.db.exists(doctype, TITLE):
            if frappe.db.get_value(doctype, TITLE, 'app') != APP:
                raise RuntimeError('Canonical administration navigation belongs to another app')
        else:
            definition = json.loads((root / folder / 'eup_administration.json').read_text())
            frappe.get_doc(definition).insert(ignore_permissions=True)
    for row in frappe.get_all('Desktop Icon', filters={'app': APP, 'standard': 1}, fields=['name']):
        frappe.db.set_value('Desktop Icon', row.name, 'hidden', int(row.name != TITLE), update_modified=False)
    # Frappe may have generated nonstandard icons from the legacy Workspaces.
    # Match both exact labels and their own sidebar targets; never hide another app.
    for row in frappe.get_all('Desktop Icon', filters={'name': ['in', ['EuP Administration v2', 'EuP Administration v3']]},
                              fields=['name', 'app', 'link_type', 'link_to']):
        if row.app in (None, '', APP) and row.link_type == 'Workspace Sidebar' and row.link_to == row.name:
            frappe.db.set_value('Desktop Icon', row.name, 'hidden', 1, update_modified=False)
    # Legacy workspaces stay available by direct route, with original contents intact.
    for row in frappe.get_all('Workspace', filters={'module': 'EuP Administration'}, fields=['name']):
        frappe.db.set_value('Workspace', row.name, 'is_hidden', 1, update_modified=False)
    frappe.clear_cache()


def show_on_saved_desks():
    """Put the single entry on desks people arranged themselves; Frappe never adds new icons to those.

    Runs once, from a patch, so an icon that somebody removes later stays removed.
    """
    if not frappe.conf.get('adm_single_navigation') or not frappe.db.table_exists('Desktop Layout'):
        return
    icon = frappe.db.get_value('Desktop Icon', TITLE, ICON_FIELDS, as_dict=True)
    if not icon:
        return
    icon.update(hidden=0, parent_icon=None)  # The patch runs before configure() shows the icon.
    for user, layout in frappe.get_all('Desktop Layout', fields=['name', 'layout'], as_list=True):
        try:
            rows = json.loads(layout or '[]')
        except ValueError:
            continue
        if not rows or not isinstance(rows, list):
            continue  # No arrangement of their own: this desk follows the standard icons.
        new = without_own_icons(rows)
        roles = frappe.get_roles(user)
        if user == 'Administrator' or any(r == 'System Manager' or r.startswith('Administration ') for r in roles):
            new.append(dict(icon))
        if new != rows:
            frappe.db.set_value('Desktop Layout', user, 'layout', json.dumps(new, default=str), update_modified=False)


def without_own_icons(rows):
    kept = []
    for row in rows:
        if row.get('label') in (TITLE, TITLE + ' v2', TITLE + ' v3'):
            continue
        if row.get('child_icons'):
            row = {**row, 'child_icons': without_own_icons(row['child_icons'])}
        kept.append(row)
    return kept
