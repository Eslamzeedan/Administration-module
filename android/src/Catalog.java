package com.eupegypt.administration.stage;

import android.content.Intent;
import android.net.Uri;
import android.text.*;
import android.widget.*;
import org.json.*;
import java.util.*;

final class Catalog {
    private static final String API="eup_administration.mobile_catalog.";
    private final Home ui;
    private JSONArray entries;
    private String query="";
    private final Set<String> expanded=new HashSet<>();
    Catalog(Home ui){this.ui=ui;}

    private String accountKey(){
        return Api.activeSite(ui)+"|"+Api.prefs(ui).getString("user","");
    }
    private String key(JSONObject row){return row.optString("kind")+":"+row.optString("name");}
    private Set<String> pins(){
        return new HashSet<>(ui.getSharedPreferences("service_pins",0).getStringSet(accountKey(),Collections.emptySet()));
    }
    private void toggle(JSONObject row,LinearLayout groups){
        Set<String> selected=pins();
        if(!selected.remove(key(row)))selected.add(key(row));
        ui.getSharedPreferences("service_pins",0).edit().putStringSet(accountKey(),selected).apply();
        render(groups);
    }
    void favorites(JSONArray allowed){
        Set<String> selected=pins();
        if(selected.isEmpty())return;
        boolean header=false;
        for(int i=0;i<allowed.length();i++){
            JSONObject row=allowed.optJSONObject(i);
            if(row==null || !selected.contains(key(row)))continue;
            if(!header){
                ui.gap(ui.body,12);
                ui.label(ui.body,Work.t("المفضلة","Favorites"),17,ui.ink,true);
                ui.gap(ui.body,6);
                header=true;
            }
            ui.button(ui.body,"★  "+title(row),()->{ui.page=2;open(row);},false);
        }
    }
    private void result(LinearLayout card,JSONObject row,LinearLayout groups,boolean saved){
        LinearLayout line=new LinearLayout(ui);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.addView(line,new LinearLayout.LayoutParams(-1,-2));
        TextView link=ui.label(line,title(row),16,ui.ink,false);
        link.setGravity(android.view.Gravity.CENTER_VERTICAL|android.view.Gravity.START);
        link.setMinimumHeight(ui.dp(52));
        link.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        ui.action(link,title(row),()->open(row));
        TextView pin=ui.label(line,saved?"★":"☆",24,saved?ui.red:ui.muted,false);
        pin.setGravity(android.view.Gravity.CENTER);
        pin.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)));
        pin.setSelected(saved);
        ui.action(pin,(saved?Work.t("إزالة من المفضلة","Unpin"):Work.t("إضافة للمفضلة","Pin"))+" "+title(row),()->toggle(row,groups));
    }
    void show(){
        ui.frame(Lang.s(R.string.ui_all_services),true);
        ui.call(()->Api.method(ui,API+"catalog",null).getJSONArray("message"), value->{
            entries=(JSONArray)value;
            EditText search=ui.field(ui.body,Lang.s(R.string.ui_search_services_or_reports),1);
            ui.label(ui.body,Work.t("اضغط ☆ لإضافة خدمة للرئيسية","Tap ☆ to pin a service to Home"),14,ui.muted,false);
            ui.gap(ui.body,8);
            LinearLayout groups=ui.col();ui.body.addView(groups);
            search.setText(query);
            render(groups);
            search.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){query=s.toString().trim();render(groups);}
                public void afterTextChanged(Editable s){}
            });
        });
    }

    void render(LinearLayout groups){
        groups.removeAllViews();
        Map<String,List<JSONObject>> sections=new LinkedHashMap<>();
        String term=ServiceSearch.normalize(query);
        Set<String> selected=pins();
        for(int i=0;i<entries.length();i++){
            JSONObject row=entries.optJSONObject(i);
            String group=Lang.systemLabel(row.optString("group"));
            String words=row.optString("name")+" "+title(row)+" "+group+" "+row.optString("label");
            if(ServiceSearch.matches(row.optString("name"),words,term))sections.computeIfAbsent(group,k->new ArrayList<>()).add(row);
        }
        if(sections.isEmpty())ui.label(groups,term.isEmpty()?Lang.s(R.string.ui_no_services_are_available_for_this_account):Lang.s(R.string.ui_no_matching_services),16,ui.muted,false);
        for(Map.Entry<String,List<JSONObject>> group:sections.entrySet()){
            LinearLayout card=ui.col();card.setBackground(ui.panel());ui.pad(card,12);groups.addView(card);ui.gap(groups,8);
            LinearLayout header=new LinearLayout(ui);header.setGravity(android.view.Gravity.CENTER_VERTICAL);header.setMinimumHeight(ui.dp(48));card.addView(header);
            String name=group.getKey();boolean visible=!term.isEmpty()||expanded.contains(name);
            TextView heading=ui.label(header,name,17,ui.ink,true);heading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            ui.label(header,String.valueOf(group.getValue().size()),14,ui.muted,false);
            if(term.isEmpty()){
                ImageView arrow=ui.icon(R.drawable.ic_back,ui.muted);arrow.setRotation(visible?90:-90);header.addView(arrow,ui.dp(20),ui.dp(20));
                ui.action(header,name+(visible?Lang.s(R.string.ui__collapse):Lang.s(R.string.ui__expand)),()->{if(!expanded.remove(name))expanded.add(name);render(groups);});
            }
            if(visible)for(JSONObject row:group.getValue())result(card,row,groups,selected.contains(key(row)));
        }
    }

    private String title(JSONObject row){
        if(Lang.arabic())return row.optString("label");
        String name=row.optString("name");
        switch(name){
            case "administration-command-center":return "Administration command center";
            case "administration-dashboard":return "Administration dashboard";
            case "administration-v3":return "Operations hub";
            default:return name.startsWith("ADM ")?name.substring(4):name;
        }
    }
    private String base(JSONObject row){return "/desk/"+Uri.encode(row.optString("name").toLowerCase(Locale.ROOT).replace(' ','-'));}
    void advanced(String label,String path){
        ui.startActivity(new Intent(ui,ServiceDesk.class).putExtra("label",label).putExtra("path",path));
    }
    private void open(JSONObject row){
        String name=row.optString("name"),label=title(row);
        switch(row.optString("kind")){
            case "Report": advanced(label,"/desk/query-report/"+Uri.encode(name));break;
            case "Page": advanced(label,"/desk/"+Uri.encode(name));break;
            default: if(row.optBoolean("single"))detail(row,name,0);else records(row,0);
        }
    }
    private void records(JSONObject row,int offset){
        String type=row.optString("name"),label=title(row),base=base(row);
        ui.frame(label,true);ui.button(ui.body,Lang.s(R.string.ui_service_directory),this::show,false);
        if(type.equals("ADM Trip"))ui.button(ui.body,Lang.s(R.string.ui_my_trips_and_car_requests),()->ui.show(1),true);
        if(type.equals("ADM Service Request"))ui.button(ui.body,Lang.s(R.string.ui_request_and_track_an_errand),()->ui.show(4),true);
        if(type.equals("ADM Facility Ticket")||type.equals("ADM Parcel")||type.equals("ADM Equipment Booking"))ui.button(ui.body,Lang.s(R.string.ui_employee_services),ui::services,false);
        if(type.equals("ADM Meeting Booking")){
            if(row.optBoolean("create"))ui.button(ui.body,Work.t("بحث وحجز قاعة","Find and book a room"),()->ui.show(10),true);
            ui.button(ui.body,Lang.s(R.string.ui_booking_calendar),()->advanced(label,base+"/view/calendar/default"),false);
        }
        ui.button(ui.body,row.optBoolean("create")?Lang.s(R.string.ui_open_form_and_add_record):Lang.s(R.string.ui_open_the_full_list),()->advanced(label,base),false);
        ui.call(()->Api.method(ui,API+"records?doctype="+Api.enc(type)+"&offset="+offset,null).getJSONArray("message"),value->{
            JSONArray rows=(JSONArray)value;
            if(rows.length()==0)ui.label(ui.card(),Lang.s(R.string.ui_no_records_available),16,ui.muted,false);
            for(int i=0;i<Math.min(rows.length(),20);i++){String id=rows.getJSONObject(i).getString("name");ui.button(ui.body,id,()->detail(row,id,offset),false);}
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->records(row,offset-20),false);
            if(rows.length()>20)ui.button(ui.body,Lang.s(R.string.ui_next),()->records(row,offset+20),false);
        });
    }
    private void detail(JSONObject row,String id,int offset){
        String label=title(row),type=row.optString("name");ui.frame(label,true);
        ui.button(ui.body,Lang.s(R.string.ui_back),()->{if(row.optBoolean("single"))show();else records(row,offset);},false);
        ui.label(ui.body,id,17,ui.ink,true);
        ui.button(ui.body,Lang.s(R.string.ui_full_form_and_actions),()->advanced(label,base(row)+(row.optBoolean("single")?"":"/"+Uri.encode(id))),true);
        ui.call(()->Api.method(ui,"eup_administration.mobile_detail.get?language="+Lang.code()+"&doctype="+Api.enc(type)+"&name="+Api.enc(id),null).getJSONArray("message"),
            value->drawFields(ui.card(),(JSONArray)value));
    }
    private void drawFields(LinearLayout box,JSONArray fields)throws JSONException{
        for(int i=0;i<fields.length();i++){
            JSONObject field=fields.getJSONObject(i);
            ui.label(box,field.getString("label"),14,ui.red,true);
            JSONArray rows=field.optJSONArray("value");
            if(rows==null)ui.label(box,field.optString("value"),17,ui.ink,false);
            else for(int j=0;j<rows.length();j++){ui.label(box,"#"+(j+1),15,ui.muted,false);drawFields(box,rows.getJSONArray(j));}
            ui.gap(box,8);
        }
    }
}
