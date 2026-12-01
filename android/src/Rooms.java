package com.eupegypt.administration.stage;

import android.app.AlertDialog;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.json.*;

final class Rooms {
    private static final String API="eup_administration.mobile_rooms.";
    private static final String[] TYPES={"Hospitality","Equipment","Other"};
    final Home ui;
    final String[] times=new String[2];
    final boolean[] wanted=new boolean[3];
    final String[] notes={"","",""},qty={"1","1","1"};
    String count="1",title="";
    Rooms(Home ui){
        this.ui=ui;
        String tomorrow=LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(1).toString();
        times[0]=tomorrow+" 09:00:00";times[1]=tomorrow+" 10:00:00";
    }
    String t(String ar,String en){return Work.t(ar,en);}
    String service(String type){
        switch(type){case "Equipment":return t("تجهيزات","Equipment");case "Hospitality":return t("ضيافة","Hospitality");case "Other":return t("أخرى","Other");default:return type;}
    }
    boolean positive(String s){try{return Integer.parseInt(s)>0;}catch(NumberFormatException ex){return false;}}
    void search(){
        ui.frame(t("حجز قاعة اجتماعات","Book a meeting room"),true);
        LinearLayout c=ui.card();
        ui.label(c,t("الموعد بتوقيت القاهرة","Meeting time in Cairo"),16,ui.ink,true);
        ui.dateButton(c,t("من","From"),times,0);ui.dateButton(c,t("إلى","To"),times,1);
        ui.label(c,t("عدد الحضور","Attendees"),15,ui.muted,false);
        EditText size=ui.field(c,t("عدد الحضور","Attendees"),2);size.setText(count);
        ui.button(c,t("بحث عن قاعة","Find rooms"),()->{
            count=size.getText().toString().trim();
            if(!positive(count)){size.setError(t("أدخل عددًا صحيحًا أكبر من صفر","Enter a positive whole number"));return;}
            if(times[0].compareTo(times[1])>=0){ui.error(new Exception(t("اختر نهاية بعد بداية الاجتماع","End time must follow start time")));return;}
            results(false);
        },true);
    }
    void results(boolean conflict){
        ui.frame(t("القاعات المتاحة","Available rooms"),true);
        if(conflict)ui.label(ui.card(),t("القاعة اتحجزت في نفس الوقت. اختار بديل؛ تفاصيل اجتماعك محفوظة.","That room was just booked. Choose another room; your meeting details are saved."),16,ui.red,true);
        ui.label(ui.body,t("عدد الحضور: ","Attendees: ")+count+" · "+times[0]+" — "+times[1],14,ui.muted,false);
        ui.button(ui.body,t("تعديل البحث","Change search"),this::search,false);
        ui.call(()->Api.method(ui,API+"available?starts_at="+Api.enc(times[0])+"&ends_at="+Api.enc(times[1])+"&attendees="+Api.enc(count),null).getJSONObject("message"),o->{
            JSONObject data=(JSONObject)o;JSONArray rows=data.getJSONArray("rooms");
            if(rows.length()==0)ui.label(ui.card(),t("لا توجد قاعة مناسبة في الموعد ده. جرّب موعدًا آخر.","No room fits this time and group size. Try another time."),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){
                JSONObject room=rows.getJSONObject(i);LinearLayout c=ui.card();
                ui.label(c,ui.val(room,"room_name"),20,ui.ink,true);
                ui.label(c,t("السعة: ","Capacity: ")+room.optInt("capacity")+t(" · دقائق التجهيز: "," · Buffer (min): ")+room.optInt("buffer_minutes"),15,ui.muted,false);
                for(String field:new String[]{"branch","floor","equipment"})if(!ui.val(room,field).isEmpty())ui.label(c,ui.val(room,field),14,ui.ink,false);
                if(data.optBoolean("can_book"))ui.button(c,t("اختيار القاعة","Select room"),()->form(room),true);
            }
        });
    }
    void form(JSONObject room){
        ui.frame(ui.val(room,"room_name"),true);LinearLayout c=ui.card();
        ui.label(c,t("عنوان الاجتماع","Meeting title"),16,ui.ink,true);EditText subject=ui.field(c,t("عنوان الاجتماع","Meeting title"),1);subject.setText(title);
        ui.label(c,t("خدمات اختيارية","Optional services"),16,ui.ink,true);
        CheckBox[] checks=new CheckBox[3];EditText[] counts=new EditText[3],descriptions=new EditText[3];
        for(int i=0;i<TYPES.length;i++){
            CheckBox box=new CheckBox(ui);checks[i]=box;box.setText(service(TYPES[i]));box.setChecked(wanted[i]);c.addView(box);
            LinearLayout opts=ui.col();c.addView(opts);
            ui.label(opts,t("الكمية","Quantity"),14,ui.muted,false);counts[i]=ui.field(opts,t("الكمية","Quantity"),2);counts[i].setText(qty[i]);
            descriptions[i]=ui.field(opts,t("تفاصيل الخدمة","Service details"),1);descriptions[i].setText(notes[i]);
            opts.setVisibility(wanted[i]?0:8);box.setOnCheckedChangeListener((button,on)->opts.setVisibility(on?0:8));
        }
        Runnable remember=()->{title=subject.getText().toString().trim();for(int i=0;i<TYPES.length;i++){wanted[i]=checks[i].isChecked();qty[i]=counts[i].getText().toString().trim();notes[i]=descriptions[i].getText().toString().trim();}};
        ui.button(c,t("تأكيد الحجز","Confirm booking"),()->{
            remember.run();
            if(title.isEmpty()){subject.setError(t("أدخل عنوان الاجتماع","Enter a meeting title"));return;}
            for(int i=0;i<TYPES.length;i++)if(wanted[i]&&!positive(qty[i])){counts[i].setError(t("راجع الكمية","Check quantity"));return;}
            ui.call(()->{
                JSONArray extras=new JSONArray();for(int i=0;i<TYPES.length;i++)if(wanted[i])extras.put(new JSONObject().put("service_type",TYPES[i]).put("quantity",Integer.parseInt(qty[i])).put("details",notes[i]));
                return Api.method(ui,API+"reserve",new JSONObject().put("room",room.getString("name")).put("title",title).put("starts_at",times[0]).put("ends_at",times[1]).put("attendees",count).put("extras",extras)).getJSONObject("message");
            },o->{JSONObject r=(JSONObject)o;if(r.optBoolean("conflict"))results(true);else details(r.getString("name"));});
        },true);
        ui.button(c,t("الرجوع للقاعات","Back to rooms"),()->{remember.run();results(false);},false);
    }
    void details(String name){
        ui.frame(t("تفاصيل حجز القاعة","Meeting booking"),true);
        ui.call(()->Api.method(ui,API+"details?name="+Api.enc(name),null).getJSONObject("message"),o->{
            JSONObject r=(JSONObject)o;LinearLayout c=ui.card();
            ui.label(c,ui.val(r,"title"),20,ui.ink,true);ui.label(c,name+" · "+new Work(ui).status(ui.val(r,"status")),15,ui.red,true);
            ui.label(c,ui.val(r,"room")+" · "+t("عدد الحضور: ","Attendees: ")+r.optInt("attendee_count"),16,ui.ink,false);
            ui.label(c,ui.val(r,"starts_at")+" — "+ui.val(r,"ends_at"),15,ui.muted,false);
            JSONArray services=r.getJSONArray("services");for(int i=0;i<services.length();i++){JSONObject s=services.getJSONObject(i);ui.label(c,service(s.getString("service_type"))+" × "+s.optInt("quantity")+"  "+ui.val(s,"details"),16,ui.ink,false);}
            if(r.optBoolean("can_cancel"))ui.button(c,t("إلغاء الحجز","Cancel booking"),()->new AlertDialog.Builder(ui).setTitle(t("إلغاء هذا الحجز؟","Cancel this booking?")).setMessage(name)
                .setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Lang.s(R.string.ui_confirm),(dlg,w)->ui.call(()->Api.method(ui,"eup_administration.services.close_booking",new JSONObject().put("name",name).put("status","Cancelled")),done->details(name))).show(),false);
            ui.button(c,Work.title("mine"),()->ui.show(8),false);
        });
    }
}
