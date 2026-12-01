package com.eupegypt.administration.stage;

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
        ui.label(content,Lang.s(R.string.ui_employee_hub),26,-1,true);
        ui.label(content,Lang.s(R.string.ui_eup_egypt_services),15,0xffd5dbe0,false);
        ui.gap(content,12);
        Button all=ui.button(content,Lang.s(R.string.ui_all_services),()->ui.show(2),true);
        all.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        ui.gap(ui.body,18);ui.label(ui.body,Lang.s(R.string.ui_quick_requests),19,ui.ink,true);ui.gap(ui.body,8);
        LinearLayout quick=new LinearLayout(ui);ui.body.addView(quick);
        tile(quick,Lang.s(R.string.ui_runner_errands),R.drawable.ic_box,4);
        quick.addView(new View(ui),ui.dp(8),1);
        tile(quick,Lang.s(R.string.ui_my_trips),R.drawable.ic_car,1);
        ui.gap(ui.body,8);ui.button(ui.body,Work.t("حجز قاعة اجتماعات","Book a meeting room"),()->ui.show(10),false);
        ui.button(ui.body,Supplies.title(),()->ui.show(11),false);
        ui.gap(ui.body,16);ui.label(ui.body,Lang.s(R.string.ui_follow_up),19,ui.ink,true);ui.gap(ui.body,8);
        LinearLayout rows=ui.col();rows.setBackground(ui.panel());ui.body.addView(rows);
        item(rows,Work.title("pending"),R.drawable.ic_check,7);
        divider(rows);item(rows,Work.title("mine"),R.drawable.ic_grid,8);
        divider(rows);item(rows,RunnerTasks.title(),R.drawable.ic_box,12);
        divider(rows);item(rows,Work.title("today"),R.drawable.ic_car,9);
        divider(rows);item(rows,Lang.s(R.string.ui_employee_services),R.drawable.ic_employee,5);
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
