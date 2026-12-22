package dev.nbt.workbench;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;

/** Shared presentation for choices, forms and confirmations. */
final class StoreSheet extends AlertDialog.Builder {
    StoreSheet(Context context){
        super(context,R.style.StoreSheetTheme);
    }

    @Override public AlertDialog create(){
        AlertDialog dialog=super.create();
        style(dialog.getWindow());
        return dialog;
    }

    static void style(Window window){
        float dp=window.getContext().getResources().getDisplayMetrics().density;
        float radius=18*dp;
        GradientDrawable surface=new GradientDrawable();
        surface.setColor(0xff101417);
        surface.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0});
        window.setBackgroundDrawable(surface);
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT);
        window.setWindowAnimations(R.style.StoreSheetMotion);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setDimAmount(.5f);
    }
}
