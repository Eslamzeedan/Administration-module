package com.eupegypt.administration.pilot;

import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.graphics.drawable.GradientDrawable;

final class Dashboard {
    private final Home ui;
    Dashboard(Home ui){this.ui=ui;}
    void show(){
        ui.frame(Lang.s(R.string.ui_employee_hub),true);
        FrameLayout hero=new FrameLayout(ui);
        hero.setBackground(ui.bg(0xff23292f,20));hero.setClipToOutline(true);
        ui.body.addView(hero,new LinearLayout.LayoutParams(-1,-2));
        ImageView map=new ImageView(ui);map.setImageResource(R.drawable.dispatch_map);
        map.setScaleType(ImageView.ScaleType.CENTER_CROP);map.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(map,new FrameLayout.LayoutParams(ui.dp(134),-1,Gravity.END));
        View fade=new View(ui);
        fade.setBackground(new GradientDrawable(Lang.arabic()?GradientDrawable.Orientation.LEFT_RIGHT:GradientDrawable.Orientation.RIGHT_LEFT,new int[]{0x0023292f,0xff23292f}));
        hero.addView(fade,new FrameLayout.LayoutParams(ui.dp(134),-1,Gravity.END));
        LinearLayout content=ui.col();ui.pad(content,18);hero.addView(content);
        ui.label(content,ui.isRunner?Work.t("مركز المندوب","Runner desk"):Lang.s(R.string.ui_employee_hub),23,-1,true);
        ui.gap(content,8);
        Button all=ui.button(content,Work.t("بحث في كل الخدمات","Search all services"),()->ui.show(2),false);
        all.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        all.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search,0,0,0);
        all.setCompoundDrawablePadding(ui.dp(8));
        if(ui.noServices()){
            ui.gap(ui.body,16);
            LinearLayout info=ui.card();
            ui.label(info,Work.t("لا توجد خدمات متاحة","No services available"),19,ui.ink,true);
            ui.gap(info,6);
            ui.label(info,Work.t("تم تسجيل الدخول. راجع مسؤول النظام للتأكد من دورك في الإدارة، ثم اضغط تحديث الصلاحيات.","Signed in. Ask your administrator to check your Administration role, then reload access."),15,ui.muted,false);
            ui.gap(info,10);
            ui.button(info,Work.t("تحديث الصلاحيات","Reload access"),ui::refreshAccess,true);
            return;
        }
        if(ui.offline){
            ui.gap(ui.body,12);
            LinearLayout note=ui.card();
            ui.label(note,Work.t("السيرفر غير متاح الآن. يمكنك متابعة مشاويرك المسندة، وتحتاج باقي الخدمات إلى اتصال.","The server is out of reach. You can continue your assigned errands; other services need a connection."),15,ui.red,true);
            ui.button(note,Work.t("إعادة المحاولة","Retry"),ui::refreshAccess,false);
        }
        int unsent=Offline.count(ui);
        if(unsent>0){
            ui.gap(ui.body,12);
            ui.button(ui.body,RunnerTasks.unsentTitle(unsent),()->ui.show(16),false);
        }
        if(ui.isRunner){
            ui.gap(ui.body,12);
            ui.button(ui.body,Work.t("مشاويري المسندة","My assigned errands"),()->ui.show(12),true);
        }else if(ui.runnerUnavailable){
            ui.button(ui.body,Work.t("تعذّر تحميل مهام المندوب · إعادة المحاولة","Retry loading runner access"),ui::refreshAccess,false);
        }
        new Catalog(ui).favorites(ui.servicesList);
        boolean car=ui.canCreate(Work.TRIP), errand=ui.canCreate(Work.ERRAND);
        boolean meeting=ui.canCreate("ADM Meeting Booking"), supply=ui.canCreate(Work.SUPPLY);
        if(car||errand||meeting||supply){
            ui.gap(ui.body,12);
            ui.label(ui.body,Work.t("طلب جديد","New request"),18,ui.ink,true);
            ui.gap(ui.body,8);
            LinearLayout line=null;
            int count=0;
            for(int dest:new int[]{13,14,10,11}){
                if((dest==13&&!car)||(dest==14&&!errand)||(dest==10&&!meeting)||(dest==11&&!supply))continue;
                if(count++%2==0 || ui.getResources().getConfiguration().fontScale>1.25f){
                    if(line!=null)ui.gap(ui.body,8);
                    line=new LinearLayout(ui);
                    ui.body.addView(line,new LinearLayout.LayoutParams(-1,-2));
                }else line.addView(new View(ui),ui.dp(8),1);
                switch(dest){
                    case 13:tile(line,Work.t("طلب سيارة","Request a car"),R.drawable.ic_car,dest);break;
                    case 14:tile(line,Work.t("مشوار إداري","New errand"),R.drawable.ic_employee,dest);break;
                    case 10:tile(line,Work.t("حجز قاعة","Book a room"),R.drawable.ic_calendar,dest);break;
                    case 11:tile(line,Work.t("مستلزمات","Supplies"),R.drawable.ic_box,dest);break;
                }
            }
        }
        ui.gap(ui.body,16);ui.label(ui.body,Lang.s(R.string.ui_follow_up),19,ui.ink,true);ui.gap(ui.body,8);
        LinearLayout rows=ui.col();rows.setBackground(ui.panel());ui.body.addView(rows);
        item(rows,Work.title("pending"),R.drawable.ic_check,7);
        if(ui.isDispatcher){divider(rows);item(rows,ErrandApprovals.runningTitle(),R.drawable.ic_employee,15);}
        if(ui.hasSummary){
            divider(rows);item(rows,ErrandGroups.title(),R.drawable.ic_box,18);
            divider(rows);item(rows,DailySummary.title(),R.drawable.ic_calendar,17);
        }
        divider(rows);item(rows,Work.title("mine"),R.drawable.ic_grid,8);
        if(ui.canRead(Work.ERRAND)){divider(rows);item(rows,Lang.s(R.string.ui_runner_errands),R.drawable.ic_box,4);}
        divider(rows);item(rows,Work.title("today"),R.drawable.ic_car,9);
        if(ui.canRead("ADM Facility Ticket")||ui.canRead("ADM Parcel")||ui.canRead("ADM Equipment Booking")){divider(rows);item(rows,Lang.s(R.string.ui_employee_services),R.drawable.ic_employee,5);}
        divider(rows);item(rows,Lang.s(R.string.ui_notification_inbox),R.drawable.ic_bell,3);
    }
    void divider(LinearLayout parent){
        View line=new View(ui);line.setBackgroundColor(0xffe9ebed);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,ui.dp(1));p.setMargins(ui.dp(12),0,ui.dp(12),0);parent.addView(line,p);
    }
    void tile(LinearLayout parent,String title,int icon,int dest){
        LinearLayout box=ui.col();box.setBackground(ui.panel());ui.pad(box,12);parent.addView(box,new LinearLayout.LayoutParams(0,-2,1));
        ImageView glyph=ui.icon(icon,ui.red);glyph.setPadding(ui.dp(7),ui.dp(7),ui.dp(7),ui.dp(7));glyph.setBackground(ui.bg(0xffffedea,10));
        box.addView(glyph,ui.dp(36),ui.dp(36));ui.gap(box,6);ui.label(box,title,16,ui.ink,true);
        ui.action(box,title,()->ui.show(dest));
    }
    void item(LinearLayout parent,String title,int icon,int dest){
        LinearLayout r=new LinearLayout(ui);r.setGravity(Gravity.CENTER_VERTICAL);ui.pad(r,12);
        parent.addView(r);r.setMinimumHeight(ui.dp(54));
        r.addView(ui.icon(icon,ui.muted),ui.dp(22),ui.dp(22));
        TextView t=ui.label(r,title,15,ui.ink,true);t.setPadding(ui.dp(8),0,ui.dp(8),0);t.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        r.addView(ui.icon(R.drawable.ic_back,ui.muted),ui.dp(14),ui.dp(14));ui.action(r,title,()->ui.show(dest));
    }
}
