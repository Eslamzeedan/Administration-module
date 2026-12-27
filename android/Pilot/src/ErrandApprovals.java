package com.eupegypt.administration.pilot;

import android.app.AlertDialog;
import android.widget.*;
import org.json.*;

final class ErrandApprovals {
    private final Home ui;
    ErrandApprovals(Home ui){this.ui=ui;}

    void list(int offset){
        ui.frame(Lang.s(R.string.ui_errand_approvals),true);
        ui.call(()->Api.method(ui,"eup_administration.mobile_errands.pending?offset="+offset,null).getJSONObject("message"),value->{
            JSONObject data=(JSONObject)value;
            JSONArray rows=data.getJSONArray("rows");
            if(rows.length()==0)ui.label(ui.card(),Lang.s(R.string.ui_no_errands_are_waiting_for_your_decision_here),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.getJSONObject(i);
                LinearLayout box=ui.card();
                ui.label(box,r.getString("name")+" · "+ui.val(r,"department"),14,ui.red,true);
                ui.label(box,ui.val(r,"purpose"),20,ui.ink,true);
                ui.label(box,ui.val(r,"service_location")+" · "+ui.val(r,"needed_by"),16,ui.muted,false);
                ui.button(box,Lang.s(R.string.ui_review_request),()->open(ui.val(r,"name")),false);
            }
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->list(offset-20),false);
            if(data.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->list(offset+20),false);
        });
    }
    void open(String name){
        ui.frame(Lang.s(R.string.ui_review_errand),true);
        ui.call(()->{
            JSONObject doc=Api.resource(ui,"/api/resource/ADM%20Service%20Request/"+android.net.Uri.encode(name),null).getJSONObject("data");
            JSONObject caps=Api.method(ui,"eup_administration.runner.capabilities?name="+Api.enc(name),null).getJSONObject("message");
            return new JSONObject().put("doc",doc).put("caps",caps);
        },value->{
            JSONObject result=(JSONObject)value,r=result.getJSONObject("doc");
            LinearLayout c=ui.card();
            ui.label(c,name+" · "+new Errands(ui).status(r.getString("status")),15,ui.red,true);
            ui.label(c,ui.val(r,"purpose"),21,ui.ink,true);
            ui.label(c,ui.val(r,"requested_by")+" · "+ui.val(r,"department"),15,ui.muted,false);
            ui.label(c,ui.val(r,"service_location")+" · "+ui.val(r,"needed_by"),16,ui.ink,false);
            if(!ui.val(r,"rejection_reason").isEmpty())ui.label(c,Lang.s(R.string.ui_reason_for_rejection_prefix)+ui.val(r,"rejection_reason"),16,ui.ink,false);
            if(!ui.val(r,"assigned_runner").isEmpty())
                ui.label(c,Work.t("المندوب المسؤول: ","Assigned runner: ")+ui.val(r,"assigned_runner"),16,ui.ink,true);
            if(result.getJSONObject("caps").optBoolean("assign")){
                String title=Work.errandDispatchTitle("Approved");
                ui.button(c,title,()->new Work(ui).dispatchErrand(name,title),true);
            }
            String user=Api.prefs(ui).getString("user","");
            if(result.getJSONObject("caps").optBoolean("approve")&&!user.equals(ui.val(r,"requested_by"))&&!user.equals(ui.val(r,"assigned_runner"))){
                ui.button(c,Lang.s(R.string.ui_approve),()->confirm(name,true),true);
                ui.button(c,Lang.s(R.string.ui_reject_with_reason),()->confirm(name,false),false);
            }
            if(result.getJSONObject("caps").optBoolean("close")&&!user.equals(ui.val(r,"requested_by"))&&!user.equals(ui.val(r,"assigned_runner"))){
                ui.label(c,Work.t("نتيجة التنفيذ: ","Result: ")+ui.val(r,"completion_notes"),16,ui.ink,false);
                ui.label(c,Work.t("إجمالي المصروف: ","Total cost: ")+ui.val(r,"actual_transport_cost")+" "+ui.val(r,"currency"),16,ui.ink,false);
                ui.button(c,Work.t("عرض الإثبات والإيصالات","View proof and receipts"),()->new Work(ui).desk(Work.ERRAND,name),false);
                ui.button(c,Work.t("تم التحقق، إغلاق المشوار","Verified, close errand"),()->close(name),true);
            }
            ui.button(ui.body,Lang.s(R.string.ui_approval_inbox),()->list(0),false);
        });
    }
    private void close(String name){
        new AlertDialog.Builder(ui).setTitle(Work.t("إغلاق المشوار بعد التحقق؟","Close the errand after verification?")).setMessage(name)
            .setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Lang.s(R.string.ui_confirm),(d,w)->
                ui.call(()->Api.method(ui,"eup_administration.runner.close_errand",new JSONObject().put("name",name)),done->open(name))).show();
    }
    private void confirm(String name,boolean approve){
        AlertDialog.Builder prompt=new AlertDialog.Builder(ui).setTitle(approve?Lang.s(R.string.ui_confirm_approval):Lang.s(R.string.ui_reject_errand)).setMessage(name);
        EditText note=new EditText(ui);
        if(!approve){note.setHint(Lang.s(R.string.ui_reason_for_rejection));prompt.setView(note);}
        AlertDialog dialog=prompt.setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Lang.s(R.string.ui_confirm),null).create();
        dialog.setOnShowListener(event->dialog.getButton(-1).setOnClickListener(v->{
            String reason=note.getText().toString().trim();
            if(!approve&&reason.isEmpty()){note.setError(Lang.s(R.string.ui_enter_a_reason_for_rejection));return;}
            dialog.dismiss();
            ui.call(()->Api.method(ui,"eup_administration.mobile_errands.decide",new JSONObject()
                .put("name",name).put("decision",approve?"approve":"reject").put("reason",reason)),done->open(name));
        }));dialog.show();
    }
}
