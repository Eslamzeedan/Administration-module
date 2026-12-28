frappe.listview_settings['ADM Service Request'] = {
  onload(listview) {
    if (!['Administration Manager', 'System Manager'].some(role => frappe.user.has_role(role))) return;
    listview.page.add_inner_button(__('Group Nearby Errands'), () => group_nearby_errands(listview));
  }
};

function group_nearby_errands(listview) {
  eup_administration.ui.call({method: 'eup_administration.errand_groups.suggestions', type: 'GET', freeze: true}).then(({message}) => {
    const groups = (message && message.groups) || [];
    if (!groups.length) {
      frappe.msgprint(__('No approved errands share an area and a day right now.'));
      return;
    }
    const text = value => frappe.utils.escape_html(String(value || ''));
    const dialog = new frappe.ui.Dialog({title: __('Group Nearby Errands'), size: 'large', fields: [{fieldname: 'groups', fieldtype: 'HTML'}]});
    const box = dialog.get_field('groups').$wrapper;
    groups.forEach(group => {
      const rows = group.errands.map(errand => `<label class="d-block mb-2"><input type="checkbox" checked value="${text(errand.name)}">
        <b>${text(errand.name)}</b> · ${text(errand.purpose)}<br><span class="text-muted">${text(errand.service_location)} ·
        ${text(frappe.datetime.str_to_user(errand.needed_by))}${errand.overdue ? ' · ' + __('Overdue') : ''}${errand.priority === 'Urgent' ? ' · ' + __('Urgent') : ''}</span></label>`).join('');
      const people = group.runners.map(runner => `<option value="${text(runner.name)}">${text(runner.full_name)}${
        runner.going ? ' · ' + __('{0} errands there already', [runner.going]) : ''}</option>`).join('');
      const section = $(`<div class="mb-4 pb-3 border-bottom"><h5>${text(group.area)} · ${text(frappe.datetime.str_to_user(group.day))}</h5>${rows}
        ${people ? `<div class="d-flex" style="gap:8px"><select class="form-control">${people}</select>
          <button class="btn btn-primary btn-sm text-nowrap">${__('Assign Selected')}</button></div>`
          : `<p class="text-muted">${__('No runner may take all of these errands.')}</p>`}</div>`).appendTo(box);
      section.find('button').on('click', () => {
        const names = section.find('input:checked').map((_, input) => input.value).get();
        if (!names.length) {
          frappe.show_alert({message: __('Select at least one errand'), indicator: 'orange'});
          return;
        }
        eup_administration.ui.call({method: 'eup_administration.errand_groups.assign', type: 'POST', freeze: true,
          args: {names: JSON.stringify(names), assignee: section.find('select').val()}}).then(() => {
          frappe.show_alert({message: __('{0} errands assigned', [names.length]), indicator: 'green'});
          dialog.hide();
          listview.refresh();
        });
      });
    });
    dialog.show();
  });
}
