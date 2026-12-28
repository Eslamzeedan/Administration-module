package com.eupegypt.administration.stage;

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
            if(result.getJSONObject("caps").optBoolean("reassign"))
                ui.button(c,Work.t("نقل لمندوب آخر","Hand to another runner"),()->reassign(name),false);
            if(result.getJSONObject("caps").optBoolean("cancel")){
                boolean started="In Progress".equals(r.getString("status"));
                ui.button(c,Work.t("إلغاء المشوار","Cancel errand"),()->cancel(name,started),false);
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
    /** Assigned and started errands, for managers who hand them over or cancel them. */
    void running(int offset){
        ui.frame(runningTitle(),true);
        ui.call(()->Api.method(ui,"eup_administration.mobile_errands.running?offset="+offset,null).getJSONObject("message"),value->{
            JSONObject data=(JSONObject)value;
            JSONArray rows=data.getJSONArray("rows");
            if(rows.length()==0)ui.label(ui.card(),Work.t("لا توجد مشاوير جارية الآن","No running errands right now"),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.getJSONObject(i);
                String name=r.getString("name");
                LinearLayout box=ui.card();
                ui.label(box,name+" · "+new Errands(ui).status(r.getString("status")),14,ui.red,true);
                ui.label(box,ui.val(r,"purpose"),19,ui.ink,true);
                String person=ui.val(r,"runner_name");
                ui.label(box,Lang.s(R.string.ui_runner)+(person.isEmpty()?ui.val(r,"assigned_runner"):person),16,ui.ink,false);
                ui.label(box,(r.optBoolean("overdue")?Work.t("متأخر · ","Overdue · "):"")+ui.val(r,"service_location")+" · "+ui.val(r,"needed_by"),15,ui.muted,false);
                ui.button(box,Work.t("متابعة ونقل أو إلغاء","Follow up, hand over or cancel"),()->open(name),false);
            }
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->running(offset-20),false);
            if(data.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->running(offset+20),false);
        });
    }
    static String runningTitle(){return Work.t("المشاوير الجارية","Running errands");}
    private void reassign(String name){
        ui.frame(Work.t("نقل لمندوب آخر","Hand to another runner"),true);
        ui.label(ui.body,name,16,ui.ink,true);
        ui.call(()->Api.method(ui,"eup_administration.mobile_errands.reassign_options?name="+Api.enc(name),null).getJSONArray("message"),result->{
            JSONArray people=(JSONArray)result;
            LinearLayout c=ui.card();
            if(people.length()==0){
                ui.label(c,Work.t("لا يوجد مندوب آخر متاح","No other runner is available"),16,ui.muted,false);
                ui.button(c,Lang.s(R.string.ui_back),()->open(name),false);
                return;
            }
            java.util.List<String> labels=new java.util.ArrayList<>(),accounts=new java.util.ArrayList<>();
            for(int i=0;i<people.length();i++){
                JSONObject person=people.getJSONObject(i);
                accounts.add(person.getString("name"));
                labels.add(ui.val(person,"full_name")+" · "+person.getString("name"));
            }
            Spinner choice=new Work(ui).select(c,Work.t("المندوب الجديد","New runner"),labels);
            EditText reason=ui.field(c,Work.t("سبب النقل","Reason for the handover"),1);
            ui.label(c,Work.t("تبقى رحلات كريم المسجلة مع المشوار، ويبدأه المندوب الجديد من هاتفه.",
                "Recorded Careem rides stay with the errand. The new runner starts it on their phone."),14,ui.muted,false);
            ui.button(c,Work.t("تأكيد النقل","Confirm handover"),()->{
                String why=reason.getText().toString().trim();
                if(why.isEmpty()){reason.setError(Work.t("اكتب سبب النقل","Enter a reason"));reason.requestFocus();return;}
                String account=accounts.get(choice.getSelectedItemPosition());
                ui.call(()->Api.method(ui,"eup_administration.runner.reassign_runner",new JSONObject()
                    .put("name",name).put("runner",account).put("reason",why)),saved->{
                        Toast.makeText(ui,Work.t("تم نقل المشوار","Errand handed over"),Toast.LENGTH_LONG).show();open(name);
                    });
            },true);
            ui.button(c,Lang.s(R.string.ui_back),()->open(name),false);
        });
    }
    private void cancel(String name,boolean started){
        EditText note=new EditText(ui);
        note.setHint(started?Work.t("سبب الإلغاء","Cancellation reason"):Work.t("سبب الإلغاء (اختياري)","Cancellation reason (optional)"));
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle(Work.t("إلغاء المشوار؟","Cancel this errand?"))
            .setMessage(name+"\n"+Work.t("لا يمكن التراجع عن الإلغاء.","This cannot be undone.")).setView(note)
            .setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Work.t("إلغاء المشوار","Cancel errand"),null).create();
        dialog.setOnShowListener(event->dialog.getButton(-1).setOnClickListener(v->{
            String reason=note.getText().toString().trim();
            if(started&&reason.isEmpty()){note.setError(Work.t("اكتب سبب الإلغاء","Enter a reason"));return;}
            dialog.dismiss();
            ui.call(()->Api.method(ui,"eup_administration.runner.cancel_request",new JSONObject().put("name",name).put("reason",reason)),
                done->open(name));
        }));dialog.show();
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
