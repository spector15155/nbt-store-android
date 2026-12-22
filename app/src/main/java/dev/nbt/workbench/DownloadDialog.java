package dev.nbt.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;

/** Release, version and storage sheets share a scrolling list. */
final class DownloadDialog {
    private final Activity activity;
    private final ArrayList<Entry> entries=new ArrayList<>();
    private final Rows rows=new Rows();
    final AlertDialog dialog;

    private record Entry(TextView note,String title,String detail,Runnable select,String action,Runnable callback){}

    DownloadDialog(Activity activity,String title,String action,Runnable callback){
        this.activity=activity;
        RecyclerView list=new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setItemAnimator(null);
        list.setAdapter(rows);
        FrameLayout panel=new FrameLayout(activity);
        panel.addView(list,new FrameLayout.LayoutParams(-1,-2));
        AlertDialog.Builder builder=new StoreSheet(activity).setTitle(title).setView(panel)
                .setNegativeButton("Close",null);
        if(callback!=null)builder.setNeutralButton(action,(d,i)->callback.run());
        dialog=builder.show();
    }

    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    TextView note(String text){
        TextView view=new TextView(activity);
        view.setTextColor(0xffa7b1bb);view.setText(text);view.setTextSize(14);
        view.setPadding(dp(24),dp(14),dp(12),dp(6));
        entries.add(new Entry(view,null,null,null,null,null));
        rows.notifyItemInserted(entries.size()-1);
        return view;
    }

    void row(String title,String detail,Runnable select,String action,Runnable callback){
        entries.add(new Entry(null,title,detail,select,action,callback));
        rows.notifyItemInserted(entries.size()-1);
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>{
        @Override public int getItemCount(){return entries.size();}
        // Each live status label belongs to its own heading and can change after a request.
        @Override public int getItemViewType(int i){return entries.get(i).note==null?0:i+1;}
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
            if(type!=0)return new RecyclerView.ViewHolder(entries.get(type-1).note){};
            return new DownloadHolder(new LinearLayout(activity));
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder,int i){
            if(holder instanceof DownloadHolder row)row.bind(entries.get(i));
        }
    }

    private final class DownloadHolder extends RecyclerView.ViewHolder{
        final LinearLayout body=new LinearLayout(activity);
        final TextView name=new TextView(activity),caption=new TextView(activity);
        final Button button=new Button(activity,null,android.R.attr.borderlessButtonStyle);
        DownloadHolder(LinearLayout row){
            super(row);
            row.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(24),dp(4),dp(8),dp(4));
            body.setOrientation(LinearLayout.VERTICAL);
            body.setGravity(Gravity.CENTER_VERTICAL);body.setMinimumHeight(dp(56));
            name.setTextSize(16);name.setTypeface(Typeface.DEFAULT_BOLD);body.addView(name);
            caption.setTextSize(13);caption.setTextColor(0xffa7b1bb);body.addView(caption);
            row.addView(body,new LinearLayout.LayoutParams(0,-2,1));
            button.setTextColor(0xff8cd7c5);button.setAllCaps(false);row.addView(button);
        }
        void bind(Entry entry){
            name.setText(entry.title);caption.setText(entry.detail);
            body.setOnClickListener(entry.select==null?null:v->{dialog.dismiss();entry.select.run();});
            body.setClickable(entry.select!=null);
            button.setVisibility(entry.callback==null?View.GONE:View.VISIBLE);
            button.setText(entry.action);
            button.setContentDescription(entry.action+" "+entry.title);
            button.setOnClickListener(entry.callback==null?null:v->{dialog.dismiss();entry.callback.run();});
        }
    }
}
