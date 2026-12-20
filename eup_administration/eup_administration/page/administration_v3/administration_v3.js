// Keep bookmarks and existing mobile links working.
frappe.pages["administration-v3"].on_page_load = function (wrapper) {
    frappe.ui.make_app_page({parent: wrapper, title: __("EuP Administration"), single_column: true});
};
frappe.pages["administration-v3"].on_page_show = function () {
    frappe.route_flags.replace_route = true;
    frappe.set_route("administration-overview");
};
