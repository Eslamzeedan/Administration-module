package com.eupegypt.administration.stage;

import android.app.*;
import android.widget.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.util.*;
import org.json.*;

final class Supplies {
    static final String API="eup_administration.mobile_supplies.";
    private final Home ui;
    Supplies(Home ui){this.ui=ui;}
    String t(String ar,String en){return Work.t(ar,en);}
    static String title(){return Work.t("طلب مستلزمات","Supply request");}
    static String waitingTitle(){return Work.t("طلبات بانتظار الصرف","Supplies awaiting issue");}
    String num(JSONObject row,String field){return new BigDecimal(row.optString(field,"0")).stripTrailingZeros().toPlainString();}
    class Entry {
        Spinner item;
        EditText qty;
    }
    void create(){
        String requestId=UUID.randomUUID().toString();
        ui.frame(title(),true);
        ui.call(()->Api.method(ui,API+"items",null).getJSONObject("message"),o->{
            JSONObject result=(JSONObject)o;JSONArray items=result.getJSONArray("items");
            LinearLayout header=ui.card();ui.label(header,t("القسم: ","Department: ")+result.getString("department"),16,ui.ink,true);
            if(items.length()==0){ui.label(header,t("لا توجد أصناف متاحة للشركة","No items are available for this company"),16,ui.muted,false);return;}
            EditText purpose=ui.field(header,t("الغرض من الطلب","Request purpose"),1);
            LocalDate[] due={LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(1)};
            Button date=ui.button(header,t("مطلوب بتاريخ ","Needed by ")+due[0],()->{},false);
            date.setOnClickListener(v->new DatePickerDialog(ui,(picker,y,m,d)->{due[0]=LocalDate.of(y,m+1,d);date.setText(t("مطلوب بتاريخ ","Needed by ")+due[0]);},due[0].getYear(),due[0].getMonthValue()-1,due[0].getDayOfMonth()).show());
            List<String> labels=new ArrayList<>();for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);labels.add(ui.val(item,"item_name")+" · "+ui.val(item,"uom")+" · "+item.getString("name"));}
            List<Entry> entries=new ArrayList<>();LinearLayout lines=ui.col();ui.body.addView(lines);
            Runnable add=()->{
                if(entries.size()>=Math.min(60,items.length()))return;
                LinearLayout box=ui.col();ui.pad(box,12);box.setBackground(ui.panel());lines.addView(box);
                Entry entry=new Entry();entries.add(entry);entry.item=new Work(ui).select(box,t("الصنف","Item"),labels);
                entry.qty=ui.field(box,t("الكمية المطلوبة","Requested quantity"),8194);entry.qty.setText("1");
                ui.button(box,t("حذف البند","Remove line"),()->{if(entries.size()>1){entries.remove(entry);lines.removeView(box);}},false);
            };
            add.run();if(items.length()>1)ui.button(ui.body,t("إضافة صنف آخر","Add another item"),add,false);
            ui.button(ui.body,t("إرسال للموافقة","Submit for approval"),()->{
                String why=purpose.getText().toString().trim();if(why.isEmpty()){purpose.setError(t("أدخل الغرض","Enter the purpose"));return;}
                JSONArray payload=new JSONArray();Set<String> used=new HashSet<>();
                try{for(Entry entry:entries){String item=items.getJSONObject(entry.item.getSelectedItemPosition()).getString("name");
                    if(!used.add(item)){ui.error(new Exception(t("اختر كل صنف مرة واحدة","Select each item only once")));return;}
                    String qty=entry.qty.getText().toString().trim();if(!valid(qty)){entry.qty.setError(t("كمية موجبة حتى 3 منازل عشرية","Enter a positive quantity with up to 3 decimals"));return;}
                    payload.put(new JSONObject().put("item",item).put("qty",qty));
                }}catch(JSONException e){ui.error(e);return;}
                ui.call(()->Api.method(ui,API+"submit",new JSONObject().put("purpose",why).put("needed_by",due[0].toString()).put("lines",payload).put("request_id",requestId)).getJSONObject("message"),done->detail(((JSONObject)done).getString("name")));
            },true);
        });
    }
    boolean valid(String text){try{BigDecimal n=new BigDecimal(text);return n.signum()>0&&n.stripTrailingZeros().scale()<=3&&n.compareTo(new BigDecimal("1000000000"))<=0;}catch(NumberFormatException e){return false;}}
    void waiting(int offset){
        ui.frame(waitingTitle(),true);
        ui.call(()->Api.method(ui,API+"waiting?offset="+offset,null).getJSONObject("message"),o->{
            JSONObject data=(JSONObject)o;JSONArray rows=data.getJSONArray("rows");
            if(rows.length()==0)ui.label(ui.card(),t("لا توجد طلبات بانتظار الصرف","No requests await issue"),16,ui.muted,false);
            for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);LinearLayout c=ui.card();
                ui.label(c,ui.val(r,"purpose"),18,ui.ink,true);ui.label(c,ui.val(r,"department")+" · "+ui.val(r,"needed_by"),15,ui.muted,false);
                ui.button(c,ui.val(r,"name")+" · "+new Work(ui).status(ui.val(r,"status")),()->detail(ui.val(r,"name")),false);}
            if(offset>0)ui.button(ui.body,Lang.s(R.string.ui_previous),()->waiting(offset-20),false);
            if(data.getBoolean("more"))ui.button(ui.body,Lang.s(R.string.ui_next),()->waiting(offset+20),false);
        });
    }
    void detail(String name){
        ui.frame(title(),true);
        ui.call(()->Api.method(ui,API+"detail?name="+Api.enc(name),null).getJSONObject("message"),o->{
            JSONObject data=(JSONObject)o;LinearLayout h=ui.card();ui.label(h,ui.val(data,"purpose"),19,ui.ink,true);
            ui.label(h,name+" · "+new Work(ui).status(ui.val(data,"status")),16,ui.red,true);
            ui.label(h,ui.val(data,"department")+" · "+ui.val(data,"date"),15,ui.muted,false);
            if(!ui.val(data,"reason").isEmpty())ui.label(h,ui.val(data,"reason"),15,ui.ink,false);
            JSONArray rows=data.getJSONArray("lines"),locations=data.getJSONArray("locations");
            for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);LinearLayout c=ui.card();
                ui.label(c,ui.val(row,"item"),18,ui.ink,true);
                ui.label(c,t("المطلوب: ","Requested: ")+num(row,"requested")+t(" · المعتمد: "," · Approved: ")+num(row,"approved"),16,ui.muted,false);
                ui.label(c,t("تم صرف ","Issued ")+num(row,"issued")+t(" · المتبقي للصرف "," · Remaining to issue ")+num(row,"remaining"),17,ui.ink,true);
                if(data.optBoolean("can_store")&&row.getDouble("remaining")>0){
                    if(locations.length()>0)ui.button(c,t("صرف من المخزن","Issue from store"),()->issue(name,row,locations),true);
                    else ui.label(c,t("لا يوجد مخزن متاح","No store is available"),15,ui.muted,false);
                }
            }
            ui.button(ui.body,Work.t("سجل الطلب","Request history"),()->ui.execution.open(Work.SUPPLY,name),false);
        });
    }
    void issue(String name,JSONObject row,JSONArray locations){
        ui.frame(t("صرف من المخزن","Issue from store"),true);LinearLayout c=ui.card();ui.label(c,ui.val(row,"item")+" · "+name,17,ui.ink,true);
        List<String> labels=new ArrayList<>();for(int i=0;i<locations.length();i++)labels.add(ui.val(locations.optJSONObject(i),"location_name"));
        Spinner loc=new Work(ui).select(c,t("المخزن","Store"),labels);EditText quantity=ui.field(c,t("كمية الصرف","Issue quantity"),8194);
        ui.label(c,t("المتاح من المعتمد: ","Remaining approved: ")+num(row,"remaining"),15,ui.muted,false);
        ui.button(c,t("تأكيد الصرف","Confirm issue"),()->{
            String amount=quantity.getText().toString().trim();
            if(!valid(amount)||new BigDecimal(amount).compareTo(new BigDecimal(num(row,"remaining")))>0){quantity.setError(t("راجع الكمية المتبقية","Check remaining quantity"));return;}
            String location=ui.val(locations.optJSONObject(loc.getSelectedItemPosition()),"name");
            ui.call(()->Api.method(ui,API+"issue",new JSONObject().put("name",name).put("line",row.getString("name")).put("location",location)
                .put("qty",amount).put("expected_issued",num(row,"issued"))).getJSONObject("message"),o->{
                    boolean posted=((JSONObject)o).optBoolean("changed");
                    Toast.makeText(ui,posted?t("تم الصرف","Issue recorded"):t("الكمية اتحدّثت بالفعل. راجع الرصيد الحالي.","Quantity already changed. Review the updated balance."),Toast.LENGTH_LONG).show();detail(name);
                });
        },true);
    }
}
