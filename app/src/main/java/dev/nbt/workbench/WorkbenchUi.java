package dev.nbt.workbench;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** Native, dependency-free screens. All network actions stay in MainActivity. */
final class WorkbenchUi {
    static final int INK=Color.rgb(20,42,67), MUTED=Color.rgb(87,104,124), TEAL=Color.rgb(8,127,117);
    private final Activity activity;
    private final LinearLayout root, pages, nav;
    private final List<ScrollView> screens=new ArrayList<>();
    private final List<Button> tabs=new ArrayList<>(), actions=new ArrayList<>(), diagnostics=new ArrayList<>();
    final EditText host,port,user,password,pin,gateway;
    final CheckBox legacy;
    final TextView output;
    final Button connect,disconnect,enable,cancel,inventory,logs,status,pick;
    private final TextView connection,operation;
    private final ProgressBar progress;

    WorkbenchUi(Activity a) {
        activity=a;
        root=column(); root.setBackgroundColor(Color.rgb(243,246,250));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout header=column(); header.setPadding(dp(22),dp(16),dp(22),dp(12));
        TextView brand=text("NBT / WORKBENCH",12,TEAL); brand.setLetterSpacing(.14f); header.addView(brand);
        connection=text("Not connected",23,INK); connection.setTypeface(null,Typeface.BOLD); header.addView(connection);
        TextView preview=text("DEVELOPMENT PREVIEW",10,MUTED); preview.setLetterSpacing(.1f); header.addView(preview);
        root.addView(header);
        operation=text("Ready · View activity  →",13,TEAL); operation.setPadding(dp(22),dp(12),dp(22),dp(12));
        operation.setMinHeight(dp(48)); operation.setBackgroundColor(Color.rgb(226,241,238)); operation.setOnClickListener(v->select(3)); root.addView(operation);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal); progress.setIndeterminate(true); progress.setVisibility(View.INVISIBLE); root.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        pages=column(); root.addView(pages,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout c=page("Connection","Connect your phone through USB-C Ethernet and ENET.");
        LinearLayout card=card(c,"SSH access","Already enabled SSH? Connect here. Activation is optional.");
        host=field(card,"Head unit address","IPv4 address",false); host.setInputType(InputType.TYPE_CLASS_PHONE);
        user=field(card,"Username","root",false); user.setText("root");
        password=field(card,"Password","Not saved",true);
        pin=field(card,"Verified host fingerprint","SHA256:…",false);
        hint(card,"Obtain this fingerprint through a trusted connection. The app will refuse a different host key.");
        LinearLayout advanced=column(); advanced.setVisibility(View.GONE);
        Button more=button(card,"Advanced settings  +",false); more.setOnClickListener(v->{boolean open=advanced.getVisibility()!=View.VISIBLE; advanced.setVisibility(open?View.VISIBLE:View.GONE); more.setText(open?"Advanced settings  −":"Advanced settings  +");});
        card.addView(advanced); port=field(advanced,"SSH port","22",false); port.setText("22"); port.setInputType(InputType.TYPE_CLASS_NUMBER);
        legacy=new CheckBox(a); legacy.setText("Legacy RSA / SHA-1 compatibility"); legacy.setTextColor(INK); legacy.setTextSize(14); advanced.addView(legacy); hint(advanced,"Enable only if the HU requires older SSH algorithms.");
        connect=button(card,"Connect to head unit",true); actions.add(connect);
        disconnect=button(card,"Disconnect",false);
        card=card(c,"Need to enable SSH?","Experimental. Not yet tested on a real HU. Keep Wi-Fi or mobile Internet available.");
        gateway=field(card,"Diagnostic gateway","IPv4 address",false); gateway.setInputType(InputType.TYPE_CLASS_PHONE);
        hint(card,"The gateway address can differ from the head unit address. You will review the VIN and data sharing before any activation commands are sent.");
        enable=button(card,"Identify vehicle…",false); actions.add(enable);
        cancel=button(card,"Cancel activation",false); cancel.setVisibility(View.GONE);
        LinearLayout d=page("Diagnostics","Read information from your connected head unit.");
        card=card(d,"Read-only tools","Connect with a verified SSH host key to use these tools.");
        inventory=button(card,"System & plugin inventory",true); logs=button(card,"Read manager logs",false); status=button(card,"Read operation status",false);
        diagnostics.add(inventory);diagnostics.add(logs);diagnostics.add(status); actions.addAll(diagnostics);
        hint(card,"Results appear in Activity. Each read is limited to 15 seconds and 64 KiB. Logs refresh only when requested.");
        LinearLayout p=page("Packages","Check a plugin build before planning deployment.");
        card=card(p,"Inspect a package","Select an NBTPM ZIP from your phone or USB storage.");
        pick=button(card,"Choose ZIP file",true); actions.add(pick);
        hint(card,"Checks file names, sizes, hashes, CRC and basic ELF format. Files stay on your phone; nothing is uploaded or installed.");
        card=card(p,"Installation unavailable","The HU installation backend still needs qualification. A successful package check does not establish firmware compatibility or safety.");
        Button install=button(card,"Install package · unavailable",false); install.setEnabled(false); install.setAlpha(.5f);
        LinearLayout logPage=page("Activity","The latest operation stays here until another operation starts.");
        card=card(logPage,"Session output","Credentials are not saved. Session output is cleared when this screen is recreated.");
        output=text("No operations yet.\n\nStart with Connection, or inspect a package offline.",13,INK); output.setTypeface(Typeface.MONOSPACE); output.setTextIsSelectable(true); output.setPadding(0,dp(12),0,dp(12)); card.addView(output);
        nav=new LinearLayout(a); nav.setPadding(dp(8),dp(6),dp(8),dp(6)); nav.setBackgroundColor(Color.WHITE);
        String[] names={"Connect","Diagnostics","Packages","Activity"};
        for(int i=0;i<names.length;i++){final int index=i;Button b=new Button(a);b.setStateListAnimator(null);b.setElevation(0);b.setText(names[i]);b.setAllCaps(false);b.setTextSize(11);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(0,0,0,0);b.setMinHeight(dp(52));nav.addView(b,new LinearLayout.LayoutParams(0,dp(52),1));b.setOnClickListener(v->select(index));tabs.add(b);}
        root.addView(nav); a.setContentView(root); root.requestApplyInsets();select(0);update(false,false,false);
    }
    void select(int index){android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE); keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);for(int i=0;i<screens.size();i++){screens.get(i).setVisibility(i==index?View.VISIBLE:View.GONE);Button b=tabs.get(i);b.setTextColor(i==index?TEAL:MUTED);b.setBackground(tint(i==index?0xffe2f1ee:Color.WHITE,12));b.setSelected(i==index);}}
    void update(boolean busy,boolean connected,boolean unlocking){connection.setText(connected?"Head unit connected":"Not connected");progress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);for(Button b:actions)b.setEnabled(!busy);for(Button b:diagnostics)b.setEnabled(!busy&&connected);connect.setEnabled(!busy&&!connected);disconnect.setEnabled(connected||busy);cancel.setVisibility(unlocking?View.VISIBLE:View.GONE);}
    void message(String message){output.setText(message);String first=message.split("\\n",2)[0];operation.setText((first.length()>75?first.substring(0,72)+"…":first)+"  · View activity →");}
    private LinearLayout page(String title,String subtitle){ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);LinearLayout content=column();content.setPadding(dp(18),dp(20),dp(18),dp(20));TextView heading=text(title,28,INK);heading.setTypeface(null,Typeface.BOLD);content.addView(heading);hint(content,subtitle);scroll.addView(content);pages.addView(scroll,new LinearLayout.LayoutParams(-1,-1));screens.add(scroll);return content;}
    private LinearLayout card(LinearLayout parent,String title,String subtitle){LinearLayout c=column();c.setPadding(dp(18),dp(18),dp(18),dp(18));c.setBackground(tint(Color.WHITE,18));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(16);parent.addView(c,lp);TextView h=text(title,18,INK);h.setTypeface(null,Typeface.BOLD);c.addView(h);hint(c,subtitle);return c;}
    private EditText field(LinearLayout parent,String label,String placeholder,boolean secret){TextView caption=text(label,13,INK);caption.setPadding(0,dp(16),0,dp(6));parent.addView(caption);EditText e=new EditText(activity);e.setId(View.generateViewId());caption.setLabelFor(e.getId());e.setHint(placeholder);e.setTextColor(INK);e.setHintTextColor(MUTED);e.setTextSize(15);e.setSingleLine(true);e.setSaveEnabled(false);e.setPadding(dp(12),dp(10),dp(12),dp(10));e.setMinHeight(dp(50));e.setBackground(tint(0xfff3f6fa,10));e.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);parent.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;}
    private Button button(LinearLayout parent,String label,boolean primary){Button b=new Button(activity);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setGravity(Gravity.CENTER);b.setMinHeight(dp(50));b.setPadding(dp(10),dp(8),dp(10),dp(8));b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff8996a4,primary?Color.WHITE:TEAL}));b.setBackgroundTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xffedf0f4,primary?TEAL:0xffe2f1ee}));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);parent.addView(b,lp);return b;}
    private void hint(LinearLayout p,String s){TextView t=text(s,13,MUTED);t.setPadding(0,dp(7),0,dp(3));t.setLineSpacing(dp(2),1);p.addView(t);}
    private TextView text(String s,int size,int color){TextView t=new TextView(activity);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private GradientDrawable tint(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
}
