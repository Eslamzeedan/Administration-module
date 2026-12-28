package com.eupegypt.administration.stage;

import android.widget.LinearLayout;
import org.json.*;

/** The manager's live summary: late errands, waiting requests, documents about to expire and Careem cost. */
final class DailySummary {
    static final String REPORT="ADM Daily Summary";
    private static final int SHOWN=30;
    private final Home ui;
    DailySummary(Home ui){this.ui=ui;}
    static String title(){return Work.t("ملخص اليوم","Today's summary");}

    void show(){
        ui.frame(title(),true);
        ui.call(()->Api.method(ui,"eup_administration.alerts.today",null).getJSONObject("message"),value->{
            JSONObject data=(JSONObject)value;
            LinearLayout cost=ui.card();
            ui.label(cost,Work.t("كريم","Careem"),18,ui.ink,true);
            money(cost,Work.t("أمس: ","Yesterday: "),data.getJSONArray("careem_yesterday"));
            money(cost,Work.t("هذا الشهر: ","This month: "),data.getJSONArray("careem_month"));
            section(Work.t("مشاوير متأخرة","Late errands"),data.getJSONArray("late"));
            section(Work.t("طلبات منتظرة","Waiting requests"),data.getJSONArray("waiting"));
            section(Work.t("مواعيد تنتهي أو منتهية","Expired or expiring"),data.getJSONArray("expiring"));
            ui.button(ui.body,Work.t("التقرير الكامل","Full report"),()->new Catalog(ui).advanced(title(),"/desk/query-report/"+android.net.Uri.encode(REPORT)),false);
        });
    }
    private void money(LinearLayout card,String label,JSONArray rows)throws JSONException{
        if(rows.length()==0)ui.label(card,label+Work.t("لا توجد رحلات","no rides"),16,ui.muted,false);
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.getJSONObject(i);
            ui.label(card,label+String.format(java.util.Locale.US,"%,.2f ",r.getDouble("cost"))+ui.val(r,"currency")+" · "+Work.t("رحلات: ","rides: ")+r.optInt("rides"),16,ui.ink,false);
        }
    }
    private void section(String title,JSONArray rows)throws JSONException{
        ui.gap(ui.body,6);ui.label(ui.body,title+" ("+rows.length()+")",19,ui.ink,true);ui.gap(ui.body,6);
        for(int i=0;i<Math.min(rows.length(),SHOWN);i++){
            JSONObject r=rows.getJSONObject(i);
            String kind=ui.val(r,"doctype"),name=ui.val(r,"name"),item=ui.val(r,"item");
            LinearLayout c=ui.card();
            if(item.isEmpty()){
                ui.label(c,Work.type(kind)+" · "+new Work(ui).status(ui.val(r,"status")),14,ui.red,true);
                ui.label(c,ui.val(r,"subject"),17,ui.ink,true);
                ui.label(c,ui.val(r,"due").split("\\.")[0]+(ui.val(r,"department").isEmpty()?"":" · "+ui.val(r,"department")),14,ui.muted,false);
            }else{
                int left=r.getInt("days_left");
                ui.label(c,item(item),14,ui.red,true);
                ui.label(c,ui.val(r,"subject"),17,ui.ink,true);
                ui.label(c,ui.val(r,"due")+" · "+(left<0?Work.t("فات الموعد","past due"):Work.t("المتبقي بالأيام: ","days left: ")+left),14,ui.muted,false);
            }
            ui.action(c,ui.val(r,"subject"),()->new Work(ui).detail(kind,name));
        }
        if(rows.length()>SHOWN)ui.label(ui.body,Work.t("الباقي في التقرير الكامل.","The rest is in the full report."),14,ui.muted,false);
    }
    private String item(String code){
        switch(code){
            case "Vehicle License":return Work.t("رخصة سيارة","Vehicle licence");
            case "Insurance":return Work.t("تأمين سيارة","Vehicle insurance");
            case "Inspection":return Work.t("فحص سيارة","Vehicle inspection");
            case "Lease":return Work.t("عقد إيجار سيارة","Vehicle lease");
            case "Driver License":return Work.t("رخصة سائق","Driver licence");
            case "Contract":return Work.t("عقد","Contract");
            case "Maintenance":return Work.t("صيانة سيارة","Vehicle maintenance");
            default:return Work.t("مستند سيارة","Vehicle document");
        }
    }
}
