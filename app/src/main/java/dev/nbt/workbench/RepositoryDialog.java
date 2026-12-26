package dev.nbt.workbench;

import android.app.*;
import android.text.InputType;
import android.widget.*;
import java.util.*;
import java.util.function.BiConsumer;

final class RepositoryDialog {
    private final Activity activity;
    private final CatalogRepository catalog;
    private final List<CatalogSource> sources;
    private final BiConsumer<List<CatalogSource>,String> save;

    RepositoryDialog(Activity activity,CatalogRepository catalog,List<CatalogSource> sources,
                     BiConsumer<List<CatalogSource>,String> save){
        this.activity=activity;this.catalog=catalog;this.sources=sources;this.save=save;
    }

    void show(){
        String[] rows=new String[sources.size()];
        for(int i=0;i<rows.length;i++){
            CatalogSource s=sources.get(i);
            rows[i]=s.name+"\n"+(s.enabled?catalog.status(s):"Disabled")+(s.unstable?" \u00b7 Unstable":"");
        }
        new StoreSheet(activity).setTitle("Repositories")
                .setItems(rows,(d,i)->edit(i))
                .setPositiveButton("Add repository",(d,w)->edit(-1))
                .setNegativeButton("Close",null).show();
    }

    private EditText field(LinearLayout box,String hint,String value){
        EditText text=new EditText(activity);
        text.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setSingleLine();text.setHint(hint);text.setText(value);
        box.addView(text);return text;
    }

    private void edit(int index){
        CatalogSource old=index<0?null:sources.get(index);
        LinearLayout box=new LinearLayout(activity);box.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad,pad/2,pad,pad/2);
        EditText name=field(box,"Name",old==null?"":old.name);
        EditText address=field(box,"owner/repo or GitHub index.json URL",old==null?"":old.location);
        Switch enabled=new Switch(activity),unstable=new Switch(activity);
        enabled.setText("Enabled");enabled.setChecked(old==null||old.enabled);
        unstable.setText("Include pre-releases");unstable.setChecked(old==null?CatalogSource.allUnstable(sources):old.unstable);
        box.addView(enabled);box.addView(unstable);
        TextView help=new TextView(activity);
        help.setText("Use a public GitHub repository or an HTTPS link to index.json on GitHub. Only add publishers you trust.");
        box.addView(help);
        ScrollView scroll=new ScrollView(activity);scroll.addView(box);
        AlertDialog dialog=new StoreSheet(activity).setTitle(old==null?"Add repository":old.name)
                .setView(scroll).setPositiveButton("Save",null).setNegativeButton("Cancel",(d,w)->show()).create();
        if(old!=null){
            Button refresh=new Button(activity);refresh.setText("Refresh this repository");
            refresh.setEnabled(old.enabled);box.addView(refresh);
            refresh.setOnClickListener(v->{dialog.dismiss();save.accept(sources,old.location);});
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL,"Remove",(d,w)->
                new StoreSheet(activity).setTitle("Remove "+old.name+"?")
                    .setMessage("Installed plugins will stay on the head unit.")
                    .setNegativeButton("Cancel",(a,b)->show())
                    .setPositiveButton("Remove",(a,b)->{sources.remove(index);save.accept(sources,"");}).show());
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                CatalogSource s=new CatalogSource(name.getText().toString(),address.getText().toString(),
                        enabled.isChecked(),unstable.isChecked());
                for(int i=0;i<sources.size();i++)if(i!=index){
                    CatalogSource other=sources.get(i);
                    if(other.name.equalsIgnoreCase(s.name)){name.setError("Name already in use");return;}
                    if(other.location.equalsIgnoreCase(s.location)){address.setError("Already added");return;}
                }
                if(old==null)sources.add(s);else sources.set(index,s);
                dialog.dismiss();save.accept(sources,s.enabled?s.location:"");
            }catch(IllegalArgumentException ex){address.setError(ex.getMessage());}
        });
    }
}
