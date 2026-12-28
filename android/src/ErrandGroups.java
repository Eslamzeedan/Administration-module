package com.eupegypt.administration.stage;

import android.widget.*;
import java.util.*;
import org.json.*;

/** Approved errands of one area and day, assigned together to one runner. */
final class ErrandGroups {
    private static final String API="eup_administration.errand_groups.";
    private final Home ui;
    ErrandGroups(Home ui){this.ui=ui;}
    static String title(){return Work.t("تجميع المشاوير القريبة","Group nearby errands");}

    void show(){
        ui.frame(title(),true);
        ui.call(()->Api.method(ui,API+"suggestions",null).getJSONObject("message").getJSONArray("groups"),value->{
            JSONArray groups=(JSONArray)value;
            if(groups.length()==0)ui.label(ui.card(),Work.t("لا توجد الآن مشاوير معتمدة في نفس المنطقة واليوم.","No approved errands share an area and a day right now."),16,ui.muted,false);
            for(int i=0;i<groups.length();i++)group(groups.getJSONObject(i));
        });
    }
    private void group(JSONObject group)throws JSONException{
        LinearLayout c=ui.card();
        ui.label(c,ui.val(group,"area"),20,ui.ink,true);
        ui.label(c,ui.val(group,"day"),15,ui.red,true);
        ui.gap(c,6);
        JSONArray errands=group.getJSONArray("errands"),people=group.getJSONArray("runners");
        List<CheckBox> boxes=new ArrayList<>();
        for(int i=0;i<errands.length();i++){
            JSONObject r=errands.getJSONObject(i);
            CheckBox box=new CheckBox(ui);
            box.setText(ui.val(r,"purpose")+"\n"+ui.val(r,"service_location")+"\n"+ui.val(r,"needed_by").split("\\.")[0]
                +(r.optBoolean("overdue")?" · "+Work.t("متأخر","Overdue"):"")+("Urgent".equals(ui.val(r,"priority"))?" · "+Work.t("عاجل","Urgent"):""));
            box.setTextSize(15);box.setTextColor(ui.ink);box.setMinimumHeight(ui.dp(48));box.setPadding(box.getPaddingLeft(),ui.dp(6),box.getPaddingRight(),ui.dp(6));box.setChecked(true);box.setTag(r.getString("name"));
            c.addView(box,new LinearLayout.LayoutParams(-1,-2));boxes.add(box);
        }
        if(people.length()==0){
            ui.label(c,Work.t("لا يوجد مندوب يمكنه تنفيذ كل هذه المشاوير.","No runner may take all of these errands."),15,ui.muted,false);
            return;
        }
        List<String> labels=new ArrayList<>(),accounts=new ArrayList<>();
        for(int i=0;i<people.length();i++){
            JSONObject p=people.getJSONObject(i);
            accounts.add(p.getString("name"));
            labels.add(ui.val(p,"full_name")+(p.optInt("going")>0?" · "+Work.t("مشاويره هناك: ","errands there: ")+p.optInt("going"):""));
        }
        Spinner choice=new Work(ui).select(c,Work.t("المندوب المسؤول","Assigned runner"),labels);
        ui.button(c,Work.t("إسناد المحدد","Assign selected"),()->{
            JSONArray names=new JSONArray();
            for(CheckBox box:boxes)if(box.isChecked())names.put(box.getTag());
            if(names.length()==0){ui.error(new Exception(Work.t("اختر مشوارًا واحدًا على الأقل","Select at least one errand")));return;}
            String account=accounts.get(choice.getSelectedItemPosition());
            ui.call(()->Api.method(ui,API+"assign",new JSONObject().put("names",names).put("assignee",account)),saved->{
                Toast.makeText(ui,Work.t("تم إسناد المشاوير: ","Errands assigned: ")+names.length(),Toast.LENGTH_LONG).show();show();
            });
        },true);
    }
}
