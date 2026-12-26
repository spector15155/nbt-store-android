package dev.nbt.workbench;

import java.util.concurrent.*;
import java.util.function.Consumer;

/** Owns work across view replacement. Reattachment never repeats a job or confirmation. */
final class RetainedTask {
    record Snapshot(boolean busy,String label,String message,boolean failed) {
        Snapshot {
            if(message==null || message.isBlank() || "null".equalsIgnoreCase(message.strip()))
                message=failed?"Operation failed. See Tools for details.":"";
        }
    }
    final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final Consumer<Runnable> dispatch;
    private Consumer<Snapshot> listener;
    private Object owner;
    private volatile Snapshot snapshot=new Snapshot(false,"","",false);
    RetainedTask(Consumer<Runnable> dispatch){this.dispatch=dispatch;}
    synchronized void attach(Object token,Consumer<Snapshot> view){owner=token;listener=view;view.accept(snapshot);}
    synchronized void detach(Object token){if(owner==token){owner=null;listener=null;}}
    Snapshot snapshot(){return snapshot;}
    void message(String message){Snapshot old=snapshot;snapshot=new Snapshot(old.busy(),old.label(),message,old.failed());emit();}
    synchronized boolean start(String label,Callable<String> job,Runnable continuation){
        if(snapshot.busy())return false;
        Object origin=owner;snapshot=new Snapshot(true,label,"",false);emit();
        executor.execute(()->{
            String result;boolean failed=false;
            try{result=job.call();}catch(Exception error){failed=true;String detail=error.getMessage();
                result=error.getClass().getSimpleName()+(detail==null || detail.isBlank()?"":": "+detail);}
            Snapshot end=new Snapshot(false,label,result,failed);
            dispatch.accept(()->{
                Consumer<Snapshot> target;boolean same;
                synchronized(this){snapshot=end;target=listener;same=owner!=null&&owner==origin;}
                if(target!=null)target.accept(end);
                if(!end.failed()&&same&&continuation!=null)continuation.run();
            });
        });return true;
    }
    private void emit(){dispatch.accept(()->{Consumer<Snapshot> target;synchronized(this){target=listener;}if(target!=null)target.accept(snapshot);});}
    void close(){executor.shutdownNow();}
}
