package com.eupegypt.administration.pilot;

import android.widget.LinearLayout;
import org.json.JSONArray;
import org.json.JSONObject;

final class RunnerTasks {
    final Home ui;
    RunnerTasks(Home ui){this.ui=ui;}
    static String title(){return Work.t("مشاويري","My assigned errands");}

    void show(String bucket,int offset){
        ui.frame(title(),true);
        String[] keys={"due","upcoming","active"};
        String[] labels={Work.t("اليوم والمتأخرة","Today and overdue"),Work.t("القادمة","Upcoming"),Work.t("قيد التنفيذ","In progress")};
        for(int i=0;i<keys.length;i++){
            final String key=keys[i];
            ui.button(ui.body,labels[i],()->show(key,0),key.equals(bucket));
        }
        String endpoint="eup_administration.mobile_errands.my_errands?bucket="+bucket+"&offset="+offset;
        ui.call(()->{
            try{
                Offline.refresh(ui);
                return Api.method(ui,endpoint,null).getJSONObject("message");
            }catch(Exception e){
                if(!Offline.unreachable(e)||!Offline.available(ui))throw e;
                return Offline.list(ui,bucket);
            }
        },value->{
            JSONObject data=(JSONObject)value;
            if(data.optBoolean("offline"))offlineNote();
            int unsent=Offline.count(ui);
            if(unsent>0)ui.button(ui.body,unsentTitle(unsent),()->ui.show(16),false);
            JSONArray rows=data.getJSONArray("rows");
            if(rows.length()==0)
                ui.label(ui.card(),Work.t("لا توجد مشاوير مسندة إليك هنا","No assigned errands here"),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.getJSONObject(i);
                String name=r.getString("name");
                LinearLayout c=ui.card();
                ui.label(c,name,14,ui.red,true);
                ui.label(c,ui.val(r,"purpose"),19,ui.ink,true);
                ui.label(c,ui.val(r,"service_location")+(ui.val(r,"area").isEmpty()?"":" · "+ui.val(r,"area")),16,ui.ink,false);
                String due=ui.val(r,"needed_by");
                ui.label(c,(r.optBoolean("overdue")?Work.t("متأخر · ","Overdue · "):"")+due,15,ui.muted,false);
                ui.button(c,Work.t("فتح المشوار","Open errand"),()->ui.execution.open(Work.ERRAND,name),false);
                if(bucket.equals("due"))
                    ui.button(c,Work.t("بدء المشوار","Start errand"),()->ui.execution.start(name),true);
            }
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->show(bucket,offset-20),false);
            if(data.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->show(bucket,offset+20),false);
        });
    }
    void offlineNote(){
        ui.label(ui.card(),Work.t("السيرفر غير متاح الآن. تعرض الشاشة آخر نسخة محفوظة: ","The server is out of reach. Showing the last saved copy: ")+Offline.savedAt(ui),15,ui.red,true);
    }
    static String unsentTitle(int count){return Work.t("في انتظار الإرسال","Waiting to be sent")+" ("+count+")";}

    /** Steps saved on this phone. The runner may retry them, or delete one the server refuses. */
    void unsent(){
        ui.frame(Work.t("في انتظار الإرسال","Waiting to be sent"),true);
        ui.call(()->Offline.steps(ui),value->{
            java.util.List<?> steps=(java.util.List<?>)value;
            if(steps.isEmpty()){ui.label(ui.card(),Work.t("كل الخطوات وصلت إلى السيرفر","Every step has reached the server"),16,ui.muted,false);return;}
            ui.button(ui.body,Work.t("إرسال الآن","Send now"),this::sendNow,true);
            for(Object item:steps){
                JSONObject step=(JSONObject)item;
                String id=step.getString("id"),problem=ui.val(step,"problem");
                LinearLayout c=ui.card();
                ui.label(c,step.getString("errand"),14,ui.red,true);
                ui.label(c,action(step.getString("action")),18,ui.ink,true);
                ui.label(c,new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.US).format(new java.util.Date(step.getLong("created"))),15,ui.muted,false);
                if(!problem.isEmpty()){
                    ui.label(c,Work.t("لم يقبله السيرفر: ","The server refused it: ")+problem,15,ui.red,false);
                    ui.button(c,Work.t("إعادة المحاولة","Retry"),()->ui.call(()->{Offline.problem(ui,step,"");return null;},done->sendNow()),false);
                }
                ui.button(c,Work.t("حذف من الهاتف","Delete from the phone"),()->new android.app.AlertDialog.Builder(ui)
                    .setTitle(Work.t("حذف هذه الخطوة؟","Delete this step?"))
                    .setMessage(Work.t("لم تصل إلى السيرفر بعد. حذفها يمسح بياناتها وصورتها من الهاتف.","It has not reached the server. Deleting it erases its details and image from the phone."))
                    .setNegativeButton(Lang.s(R.string.ui_back),null)
                    .setPositiveButton(Work.t("حذف","Delete"),(d,w)->ui.call(()->{Offline.remove(ui,id);return null;},done->unsent())).show(),false);
            }
        });
    }
    private void sendNow(){
        ui.call(()->{
            try{Offline.flush(ui,null);return "";}
            catch(Offline.SignedOut e){return Work.t("انتهت الجلسة. سجل الدخول من جديد بنفس الحساب، ولن تُفقد الخطوات المحفوظة.","Your session ended. Sign in again with the same account; saved steps are kept.");}
            catch(Exception e){if(!Offline.unreachable(e))throw e;return Work.t("السيرفر ما زال غير متاح. ستُرسل الخطوات تلقائيًا عند عودة الاتصال.","The server is still out of reach. The steps will be sent when the connection returns.");}
        },message->{unsent();if(!((String)message).isEmpty())android.widget.Toast.makeText(ui,(String)message,android.widget.Toast.LENGTH_LONG).show();});
    }
    private static String action(String code){
        switch(code){
            case "start":return Work.t("بدء المشوار","Start errand");
            case "ride":return Work.t("مصروف وإيصال","Fare and receipt");
            default:return Work.t("إثبات التنفيذ","Completion proof");
        }
    }
}
