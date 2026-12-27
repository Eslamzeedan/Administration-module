package com.eupegypt.administration.stage;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.*;
import java.util.*;
import org.json.*;

final class Work {
    static final String API="eup_administration.mobile_work.";
    static final String TRIP="ADM Trip", ERRAND="ADM Service Request", SUPPLY="ADM Supply Request";
    final Home ui;
    Work(Home ui){this.ui=ui;}
    static String t(String ar,String en){return Lang.arabic()?ar:en;}
    static String title(String view){
        switch(view){
            case "pending":return t("مطلوب مني","My approval inbox");
            case "today":return t("مهامي اليوم","Today's tasks");
            default:return t("طلباتي","My requests");
        }
    }
    static String type(String kind){
        switch(kind){
            case TRIP:return t("طلب سيارة","Car request");
            case ERRAND:return t("مشوار مندوب","Runner errand");
            case SUPPLY:return t("طلب مستلزمات","Supply request");
            case "ADM Meeting Booking":return t("حجز قاعة","Room booking");
            default:return t("طلب خدمة","Service request");
        }
    }
    String status(String code){
        switch(code){
            case "Requested":return t("بانتظار مسؤول الحركة","Awaiting dispatch approval");
            case "Assigned":return t("تم الإسناد","Assigned");
            case "Approved":return t("تمت الموافقة","Approved");
            case "Confirmed":return t("حجز مؤكد","Confirmed");
            case "Partially Issued":return t("صرف جزئي","Partially issued");
            case "Fulfilled":return t("تم الصرف بالكامل","Fully issued");
            default:return new Errands(ui).status(code);
        }
    }
    void queue(String view,int offset){
        ui.frame(title(view),true);
        if(view.equals("mine") && ui.canCreate(TRIP))ui.button(ui.body,t("طلب سيارة جديد","Request a car"),ui::newTrip,true);
        if(view.equals("mine") && ui.canCreate(SUPPLY))ui.button(ui.body,Supplies.title(),()->new Supplies(ui).create(),false);
        String endpoint=view.equals("pending")?Supplies.API+"pending?offset="+offset:API+"queue?view="+view+"&offset="+offset;
        ui.call(()->Api.method(ui,endpoint,null).getJSONObject("message"),o->{
            JSONObject result=(JSONObject)o;JSONArray rows=result.getJSONArray("rows");
            if(result.optBoolean("can_store"))ui.button(ui.body,Supplies.waitingTitle(),()->new Supplies(ui).waiting(0),true);
            if(rows.length()==0)ui.label(ui.card(),t("لا توجد طلبات هنا حاليًا","Nothing here at the moment."),16,ui.muted,false);
            for(int i=0;i<rows.length();i++)card(rows.getJSONObject(i),view);
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->queue(view,offset-20),false);
            if(result.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->queue(view,offset+20),false);
        });
    }
    void card(JSONObject r,String view){
        String name=ui.val(r,"name"),kind=ui.val(r,"kind"),place=ui.val(r,"location");
        LinearLayout c=ui.card();
        ui.label(c,type(kind)+" · "+name,14,ui.red,true);
        ui.label(c,ui.val(r,"title"),19,ui.ink,true);
        ui.label(c,status(ui.val(r,"status")),16,ui.ink,false);
        if(view.equals("mine")){
            String next=nextActor(kind,ui.val(r,"status"));
            if(!next.isEmpty())ui.label(c,t("الإجراء عند: ","Next action: ")+next,15,ui.muted,false);
        }
        String date=ui.val(r,"date");if(!date.isEmpty())ui.label(c,date,15,ui.muted,false);
        if(!place.isEmpty())ui.label(c,place,15,ui.muted,false);
        for(String key:new String[]{"driver","vehicle","reason"})if(!ui.val(r,key).isEmpty())ui.label(c,ui.val(r,key),15,ui.ink,false);
        if(view.equals("today")&&!place.isEmpty())ui.button(c,t("فتح الخريطة","Open map"),()->{
            Intent map=new Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="+Uri.encode(place)));
            try{ui.startActivity(map);}catch(android.content.ActivityNotFoundException e){ui.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://maps.google.com/?q="+Uri.encode(place))));}
        },false);
        ui.button(c,view.equals("today")?t("تنفيذ المهمة","Work on task"):t("تفاصيل وإجراءات الطلب","Details and actions"),()->{
            if("ADM Meeting Booking".equals(kind))new Rooms(ui).details(name);
            else if(SUPPLY.equals(kind))new Supplies(ui).detail(name);
            else if(view.equals("pending"))detail(kind,name);else ui.execution.open(kind,name);
        },view.equals("today"));
        if(view.equals("pending")&&kind.equals(SUPPLY)){
            ui.button(c,t("مراجعة الكميات المطلوبة","Review requested quantities"),()->reviewSupply(name),true);
        }
        if(view.equals("pending") && kind.equals(ERRAND) && r.optBoolean("can_dispatch")){
            String label=errandDispatchTitle(r.optString("status"));
            ui.button(c,label,()->dispatchErrand(name,label),true);
        }
        if(view.equals("pending")&&kind.equals(TRIP)){
            ui.button(c,t("موافقة وإسناد","Approve and assign"),()->dispatch(name),true);
            ui.button(c,t("رفض الطلب","Reject request"),()->reject(kind,name),false);
        }
    }
    String nextActor(String kind,String state){
        switch(state){
            case "Draft":return t("صاحب الطلب","Requester");
            case "Requested":return t("مسؤول الحركة","Dispatch manager");
            case "Pending Approval":return t("مسؤول الموافقة","Approver");
            case "Approved":return kind.equals(SUPPLY)?t("أمين المخزن","Storekeeper"):kind.equals(ERRAND)?t("مسؤول الإسناد","Dispatcher"):"";
            case "Assigned":case "In Progress":return kind.equals(TRIP)?t("السائق","Driver"):kind.equals(ERRAND)?t("المندوب","Runner"):"";
            case "Partially Issued":return t("أمين المخزن","Storekeeper");
            case "Completed":return kind.equals(ERRAND)?t("مسؤول الموافقة للتحقق","Approver, to verify"):"";
            default:return "";
        }
    }
    void detail(String kind,String name){
        if(kind.equals(ERRAND)){new ErrandApprovals(ui).open(name);return;}
        desk(kind,name);
    }
    void desk(String kind,String name){
        new Catalog(ui).advanced(type(kind),"/desk/"+kind.toLowerCase(Locale.ROOT).replace(' ','-')+"/"+Uri.encode(name));
    }
    void reviewSupply(String name){
        ui.frame(type(SUPPLY),true);
        ui.call(()->Api.resource(ui,"/api/resource/ADM%20Supply%20Request/"+Uri.encode(name),null).getJSONObject("data"),o->{
            JSONObject doc=(JSONObject)o;LinearLayout c=ui.card();ui.label(c,name,17,ui.red,true);
            JSONArray items=doc.getJSONArray("items");for(int i=0;i<items.length();i++){JSONObject line=items.getJSONObject(i);ui.label(c,ui.val(line,"item")+" × "+ui.val(line,"requested_qty"),17,ui.ink,false);}
            ui.button(c,t("اعتماد الكميات المعروضة","Approve displayed quantities"),()->decision(SUPPLY,name,"approve",null,null,""),true);
            ui.button(c,t("رفض الطلب","Reject request"),()->reject(SUPPLY,name),false);
        });
    }
    Spinner select(LinearLayout box,String title,List<String> values){
        ui.label(box,title,16,ui.ink,true);
        Spinner spin=new Spinner(ui);spin.setAdapter(new ArrayAdapter<>(ui,android.R.layout.simple_spinner_dropdown_item,values));box.addView(spin);return spin;
    }
    static String errandDispatchTitle(String status){
        return "Approved".equals(status) ? t("إسناد لمندوب","Assign runner") : t("موافقة وإسناد لمندوب","Approve and assign runner");
    }
    void dispatchErrand(String name,String title){
        ui.frame(title,true);
        ui.label(ui.body,name,16,ui.ink,true);
        String api="eup_administration.mobile_errands.";
        ui.call(()->Api.method(ui,api+"dispatch_options?name="+Api.enc(name),null).getJSONArray("message"),result->{
            JSONArray people=(JSONArray)result;
            LinearLayout c=ui.card();
            if(people.length()==0){
                ui.label(c,t("لا يوجد مندوب نشط متاح للإسناد","No active runner available for assignment"),16,ui.muted,false);
                return;
            }
            List<String> labels=new ArrayList<>(),accounts=new ArrayList<>();
            for(int i=0;i<people.length();i++){
                JSONObject person=people.getJSONObject(i);
                String account=person.getString("name");
                accounts.add(account);
                labels.add(person.optString("full_name")+" · "+account);
            }
            Spinner choice=select(c,t("المندوب المسؤول","Assigned runner"),labels);
            ui.button(c,t("تأكيد الإسناد","Confirm assignment"),()->ui.call(
                ()->Api.method(ui,api+"dispatch",new JSONObject().put("name",name).put("assignee",accounts.get(choice.getSelectedItemPosition()))),
                saved->new ErrandApprovals(ui).open(name)),true);
        });
    }
    void dispatch(String name){
        ui.frame(t("موافقة وإسناد","Approve and assign"),true);ui.label(ui.body,name,16,ui.ink,true);
        ui.call(()->Api.method(ui,API+"resources?name="+Api.enc(name),null).getJSONObject("message"),o->{
            JSONObject data=(JSONObject)o;JSONArray cars=data.getJSONArray("vehicles"),people=data.getJSONArray("drivers");LinearLayout c=ui.card();
            if(cars.length()==0||people.length()==0){ui.label(c,t("لا توجد سيارة أو سائق متاح","No vehicle or driver available."),16,ui.muted,false);return;}
            List<String> vehicles=new ArrayList<>(),drivers=new ArrayList<>(),ids=new ArrayList<>();
            for(int i=0;i<cars.length();i++)vehicles.add(cars.getString(i));
            for(int i=0;i<people.length();i++){JSONObject p=people.getJSONObject(i);ids.add(p.getString("name"));drivers.add(ui.val(p,"driver_name")+" · "+p.getString("name"));}
            Spinner vehicle=select(c,t("السيارة","Vehicle"),vehicles),driver=select(c,t("السائق","Driver"),drivers);
            ui.button(c,t("تأكيد الإسناد","Confirm assignment"),()->decision(TRIP,name,"approve",vehicles.get(vehicle.getSelectedItemPosition()),ids.get(driver.getSelectedItemPosition()),""),true);
        });
    }
    void reject(String kind,String name){
        EditText reason=new EditText(ui);reason.setHint(t("سبب الرفض","Rejection reason"));
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle(name).setView(reason).setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Lang.s(R.string.ui_confirm),null).create();
        dialog.setOnShowListener(e->dialog.getButton(-1).setOnClickListener(v->{String text=reason.getText().toString().trim();if(text.isEmpty()){reason.setError(reason.getHint());return;}dialog.dismiss();decision(kind,name,"reject",null,null,text);}));dialog.show();
    }
    void decision(String kind,String name,String action,String vehicle,String driver,String reason){
        ui.call(()->Api.method(ui,API+"decide",new JSONObject().put("kind",kind).put("name",name).put("action",action).put("vehicle",vehicle).put("driver",driver).put("reason",reason)),o->{
            Toast.makeText(ui,t("تم تسجيل القرار","Decision saved"),Toast.LENGTH_LONG).show();queue("pending",0);
        });
    }
}
