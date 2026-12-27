frappe.ui.form.on('ADM Vehicle', {
    refresh(frm) {
        const manager = ['Administration Manager', 'System Manager'].some(role => frappe.user.has_role(role));
        if (frm.is_new() || !manager) return;
        frm.add_custom_button(__('Correct Odometer'), () => frappe.prompt([
            {fieldname: 'odometer', label: __('Correct Reading'), fieldtype: 'Float', reqd: 1, default: frm.doc.last_odometer},
            {fieldname: 'reason', label: __('Reason'), fieldtype: 'Small Text', reqd: 1},
        ], values => eup_administration.ui.call({method: 'eup_administration.services.correct_odometer', type: 'POST',
            args: {vehicle: frm.doc.name, ...values}, freeze: true}).then(() => frm.reload_doc()), __('Correct Odometer')));
    }
});
