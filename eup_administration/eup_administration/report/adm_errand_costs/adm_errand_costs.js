frappe.query_reports["ADM Errand Costs"] = {
    filters: [
        {fieldname: 'from_date', label: __('From'), fieldtype: 'Date', default: frappe.datetime.month_start(), reqd: 1},
        {fieldname: 'to_date', label: __('To'), fieldtype: 'Date', default: frappe.datetime.get_today(), reqd: 1},
        {fieldname: 'group_by', label: __('Group By'), fieldtype: 'Select', reqd: 1, default: 'Department, Runner and Month',
            options: ['Department, Runner and Month', 'Department', 'Runner', 'Month'].map(value => ({value, label: __(value)}))},
        {fieldname: 'company', label: __('Company'), fieldtype: 'Link', options: 'Company'},
        {fieldname: 'department', label: __('Department'), fieldtype: 'Link', options: 'Department'},
        {fieldname: 'runner', label: __('Runner'), fieldtype: 'Link', options: 'User'}
    ]
};
