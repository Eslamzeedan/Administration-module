package com.eupegypt.administration.stage;

import android.app.AlertDialog;
import android.widget.*;
import org.json.*;

final class Errands {
    private static final String RESOURCE = "/api/resource/ADM%20Service%20Request";
    private static final String[] TYPES = {"Bank","Shipping","Government","HR","Purchasing","Delivery","Other"};
    private final String[] LABELS = {Lang.s(R.string.ui_bank),Lang.s(R.string.ui_shipping),Lang.s(R.string.ui_government),Lang.s(R.string.ui_human_resources),Lang.s(R.string.ui_purchasing),Lang.s(R.string.ui_delivery),Lang.s(R.string.ui_other)};
    private final Home ui;
    Errands(Home ui) { this.ui = ui; }

    void list(int offset) {
        ui.frame(Lang.s(R.string.ui_runner_errands),true);
        if(ui.canCreate(Work.ERRAND))ui.button(ui.body,Lang.s(R.string.ui_request_an_errand),this::form,true);
        ui.call(()->{
            String user=Api.prefs(ui).getString("user","");
            String filters=new JSONArray().put(new JSONArray().put("requested_by").put("=").put(user)).toString();
            String fields="[\"name\",\"purpose\",\"status\",\"service_location\",\"needed_by\",\"assigned_runner\"]";
            String query="?fields="+Api.enc(fields)+"&filters="+Api.enc(filters)+"&order_by="+Api.enc("creation desc, name desc")
                +"&limit_page_length=21&limit_start="+offset;
            return Api.resource(ui,RESOURCE+query,null).getJSONArray("data");
        },result->{
            JSONArray rows=(JSONArray)result;
            if(rows.length()==0)ui.label(ui.card(),Lang.s(R.string.ui_no_errands_on_this_page),16,ui.muted,false);
            for(int i=0;i<Math.min(rows.length(),20);i++) {
                JSONObject row=rows.getJSONObject(i);
                String name=row.getString("name"),state=row.getString("status");
                LinearLayout card=ui.card();
                ui.label(card,ui.val(row,"purpose"),19,ui.ink,true);
                ui.label(card,name+" · "+status(state),15,ui.red,true);
                ui.label(card,ui.val(row,"service_location")+" · "+ui.val(row,"needed_by"),15,ui.muted,false);
                String runner=ui.val(row,"assigned_runner");
                if(!runner.isEmpty())ui.label(card,Lang.s(R.string.ui_runner)+runner,15,ui.ink,false);
                if(state.equals("Draft"))ui.button(card,Lang.s(R.string.ui_send_for_approval),()->submit(name),false);
            }
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->list(offset-20),false);
            if(rows.length()>20)ui.button(ui.body,Lang.s(R.string.ui_next),()->list(offset+20),false);
        });
    }

    String status(String value) {
        switch(value) {
            case "Draft": return Lang.s(R.string.ui_draft);
            case "Pending Approval": return Lang.s(R.string.ui_pending_approval);
            case "Approved": return Lang.s(R.string.ui_awaiting_runner_assignment);
            case "Assigned": return Lang.s(R.string.ui_runner_assigned);
            case "In Progress": return Lang.s(R.string.ui_in_progress);
            case "Completed": return Lang.s(R.string.ui_completed);
            case "Closed": return Lang.s(R.string.ui_closed);
            case "Cancelled": return Lang.s(R.string.ui_cancelled);
            case "Rejected": return Lang.s(R.string.ui_rejected);
            default: return value;
        }
    }
    private Spinner choices(LinearLayout card,String title,String[] options){
        ui.label(card,title,15,ui.muted,false);
        Spinner spinner=new Spinner(ui);
        spinner.setAdapter(new ArrayAdapter<String>(ui,android.R.layout.simple_spinner_dropdown_item,options));
        card.addView(spinner);return spinner;
    }
    void form(){
        ui.frame(Lang.s(R.string.ui_request_an_errand),true);
        ui.call(()->{
            try{return Api.method(ui,"eup_administration.errand_areas.options",null).getJSONArray("message");}
            catch(Exception e){return new JSONArray();}  // Optional, and unknown to servers before 4.3.0.
        },areas->form((JSONArray)areas));
    }
    private void form(JSONArray areas)throws JSONException{
        String requestId=java.util.UUID.randomUUID().toString();
        ui.frame(Lang.s(R.string.ui_request_an_errand),true);
        LinearLayout card=ui.card();
        Spinner type=choices(card,Lang.s(R.string.ui_errand_type),LABELS);
        EditText purpose=ui.field(card,Lang.s(R.string.ui_purpose_of_errand),1);
        EditText location=ui.field(card,Lang.s(R.string.ui_service_location),1);
        String[] names=new String[areas.length()+1];
        names[0]=Work.t("حسب المكان المكتوب","From the written location");
        for(int i=1;i<names.length;i++)names[i]=areas.getString(i-1);
        Spinner area=names.length==1?null:choices(card,Work.t("المنطقة (اختياري)","Area (optional)"),names);
        Spinner priority=choices(card,Lang.s(R.string.ui_priority),new String[]{Lang.s(R.string.ui_normal),Lang.s(R.string.ui_urgent)});
        String[] date={""};
        ui.dateButton(card,Lang.s(R.string.ui_required_by),date,0);
        ui.button(card,Lang.s(R.string.ui_send_for_approval),()->{
            String why=purpose.getText().toString().trim(),where=location.getText().toString().trim();
            if(why.isEmpty()){purpose.setError(Lang.s(R.string.ui_enter_the_purpose_of_the_errand));return;}
            if(where.isEmpty()){location.setError(Lang.s(R.string.ui_enter_the_service_location));return;}
            if(date[0].isEmpty()){ui.error(new Exception(Lang.s(R.string.ui_select_the_required_date_and_time)));return;}
            String kind=TYPES[type.getSelectedItemPosition()], urgency=priority.getSelectedItemPosition()==1?"Urgent":"Normal";
            String zone=area==null||area.getSelectedItemPosition()==0?"":names[area.getSelectedItemPosition()];
            ui.call(()->{
                JSONObject doc=new JSONObject().put("request_type",kind).put("purpose",why).put("service_location",where)
                    .put("priority",urgency).put("needed_by",date[0]);
                if(!zone.isEmpty())doc.put("service_area",zone);
                return Api.method(ui,"eup_administration.mobile_errands.create",new JSONObject().put("values",doc)
                    .put("request_id",requestId)).getJSONObject("message").getString("name");
            },id->submitted((String)id));
        },true);
    }
    private void submit(String name){
        ui.call(()->Api.method(ui,"eup_administration.runner.submit_request",new JSONObject().put("name",name)),
            result->submitted(name));
    }
    private void submitted(String name){
        list(0);Toast.makeText(ui,Lang.s(R.string.ui_submitted)+name+Lang.s(R.string.ui__for_approval),Toast.LENGTH_LONG).show();
    }
}
