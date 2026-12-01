package com.eupegypt.administration.stage;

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
        ui.call(()->Api.method(ui,endpoint,null).getJSONObject("message"),value->{
            JSONObject data=(JSONObject)value;
            JSONArray rows=data.getJSONArray("rows");
            if(rows.length()==0)
                ui.label(ui.card(),Work.t("لا توجد مشاوير مسندة إليك هنا","No assigned errands here"),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.getJSONObject(i);
                String name=r.getString("name");
                LinearLayout c=ui.card();
                ui.label(c,name,14,ui.red,true);
                ui.label(c,ui.val(r,"purpose"),19,ui.ink,true);
                ui.label(c,ui.val(r,"service_location"),16,ui.ink,false);
                String due=ui.val(r,"needed_by");
                ui.label(c,(r.optBoolean("overdue")?Work.t("متأخر · ","Overdue · "):"")+due,15,ui.muted,false);
                ui.button(c,Work.t("فتح المشوار","Open errand"),()->ui.execution.open(Work.ERRAND,name),false);
                if(bucket.equals("due"))
                    ui.button(c,Work.t("بدء المشوار","Start errand"),()->ui.call(()->Api.method(ui,
                        "eup_administration.runner.start_errand",new JSONObject().put("name",name)),saved->ui.execution.open(Work.ERRAND,name)),true);
            }
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->show(bucket,offset-20),false);
            if(data.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->show(bucket,offset+20),false);
        });
    }
}
