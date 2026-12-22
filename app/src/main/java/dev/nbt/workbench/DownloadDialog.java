package dev.nbt.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.*;

/** Scrollable list with independent selection and file actions. */
final class DownloadDialog {
    private final Activity activity;
    private final LinearLayout list;
    final AlertDialog dialog;
    DownloadDialog(Activity activity,String title,String action,Runnable callback){
        this.activity=activity;
        list=new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(activity);scroll.addView(list);
        AlertDialog.Builder builder=new AlertDialog.Builder(activity).setTitle(title).setView(scroll)
                .setNegativeButton("Close",null);
        if(callback!=null)builder.setNeutralButton(action,(d,i)->callback.run());
        dialog=builder.show();
    }

    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    TextView note(String text){
        TextView view=new TextView(activity);
        view.setText(text);view.setTextSize(14);view.setPadding(dp(24),dp(14),dp(12),dp(6));
        list.addView(view);return view;
    }

    void row(String title,String detail,Runnable select,String action,Runnable callback){
        LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24),dp(4),dp(8),dp(4));
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_VERTICAL);body.setMinimumHeight(dp(56));
        TextView name=new TextView(activity);name.setText(title);name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT_BOLD);body.addView(name);
        TextView caption=new TextView(activity);caption.setText(detail);caption.setTextSize(13);body.addView(caption);
        row.addView(body,new LinearLayout.LayoutParams(0,-2,1));
        if(select!=null)body.setOnClickListener(v->{dialog.dismiss();select.run();});
        if(callback!=null){
            Button button=new Button(activity,null,android.R.attr.borderlessButtonStyle);
            button.setAllCaps(false);button.setText(action);button.setContentDescription(action+" "+title);
            button.setOnClickListener(v->{dialog.dismiss();callback.run();});row.addView(button);
        }
        list.addView(row);
    }
}
