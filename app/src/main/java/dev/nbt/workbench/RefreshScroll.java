package dev.nbt.workbench;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import android.view.animation.*;
import android.widget.FrameLayout;
import java.util.function.*;

/** Pull feedback is drawn over the viewport, without remeasuring the list on each frame. */
final class RefreshScroll extends FrameLayout {
    private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final float density,slop;
    private final BooleanSupplier available;
    private final Runnable refresh;
    private final IntConsumer swipe;
    private float x,y,offset;
    private boolean atTop,armed,refreshing,finishing,done,success;
    private int gesture;
    private long started;
    private ValueAnimator spring;
    private final Runnable settle=()->move(0,true);

    RefreshScroll(Context context,BooleanSupplier available,Runnable refresh,IntConsumer swipe){
        super(context);
        this.available=available;this.refresh=refresh;this.swipe=swipe;
        density=getResources().getDisplayMetrics().density;
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);stroke.setStrokeWidth(2*density);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    private void position(float value){
        offset=Math.max(0,value);
        if(getChildCount()>0)getChildAt(0).setTranslationY(offset);
        invalidate();
    }
    private void move(float target,boolean bounce){
        if(spring!=null)spring.cancel();
        spring=ValueAnimator.ofFloat(offset,target);
        spring.setDuration(bounce?320:170);
        spring.setInterpolator(bounce?new OvershootInterpolator(.9f):new DecelerateInterpolator());
        spring.addUpdateListener(a->position((float)a.getAnimatedValue()));
        spring.start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            atTop=getChildCount()>0&&!getChildAt(0).canScrollVertically(-1)&&offset==0&&!refreshing&&available.getAsBoolean();
            gesture=0;armed=false;x=event.getX();y=event.getY();
        }
        float dx=event.getX()-x,dy=event.getY()-y;
        if(action==MotionEvent.ACTION_MOVE&&gesture==0&&Math.max(Math.abs(dx),Math.abs(dy))>slop){
            if(swipe!=null&&Math.abs(dx)>Math.abs(dy)*1.5f)gesture=2;
            else if(atTop&&dy>Math.abs(dx))gesture=1;
            else gesture=-1;
            if(gesture>0){
                MotionEvent cancel=MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                if(gesture==1){done=false;if(spring!=null)spring.cancel();}
            }
        }
        if(gesture<=0){super.dispatchTouchEvent(event);return true;}
        if(action==MotionEvent.ACTION_MOVE&&gesture==1){
            float distance=Math.max(0,dy-slop)/density;
            position((float)(96*density*(1-Math.exp(-distance/130))));
            boolean ready=offset>=54*density;
            if(ready&&!armed)performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            armed=ready;
        }
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            boolean released=action==MotionEvent.ACTION_UP;
            if(gesture==2){
                if(released&&Math.abs(dx)>60*density)swipe.accept(dx<0?1:-1);
            }else if(released&&armed&&available.getAsBoolean()){
                refreshing=true;started=SystemClock.uptimeMillis();move(48*density,false);
                refresh.run();postInvalidateOnAnimation();
            }else move(0,true);
            gesture=0;
        }
        return true;
    }

    void finish(boolean ok){
        if(!refreshing||finishing)return;
        finishing=true;
        postDelayed(()->{
            refreshing=false;finishing=false;success=ok;done=true;invalidate();postDelayed(settle,ok?280:180);
        },Math.max(0,420-(SystemClock.uptimeMillis()-started)));
    }

    @Override protected void dispatchDraw(Canvas canvas){
        super.dispatchDraw(canvas);
        if(offset<1)return;
        float progress=Math.min(1,offset/(54*density));
        float r=10*density;
        int saved=canvas.save();
        canvas.translate(getWidth()/2f,getScrollY()+offset/2);
        canvas.scale(.55f+.45f*progress,.55f+.45f*progress);
        stroke.setColor(done&&!success?0xffffa9a3:0xff8cd7c5);
        stroke.setAlpha((int)(255*Math.min(1,progress*1.35f)));
        path.reset();
        if(done){
            if(success){path.moveTo(-r*.8f,0);path.lineTo(-r*.22f,r*.55f);path.lineTo(r*.86f,-r*.6f);}
            else{path.moveTo(-r*.55f,-r*.55f);path.lineTo(r*.55f,r*.55f);path.moveTo(r*.55f,-r*.55f);path.lineTo(-r*.55f,r*.55f);}
        }else{
            float turn=refreshing?(SystemClock.uptimeMillis()-started)*.48f:progress*210-210;
            canvas.rotate(turn);
            canvas.drawArc(-r,-r,r,r,50,270,false,stroke);
            canvas.rotate(-40);
            path.moveTo(r*.52f,-r*.34f);path.lineTo(r,0);path.lineTo(r*1.32f,-r*.45f);
            if(refreshing)postInvalidateOnAnimation();
        }
        canvas.drawPath(path,stroke);canvas.restoreToCount(saved);
    }
}
