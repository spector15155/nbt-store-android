package dev.nbt.workbench;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Small consistent line icons; no font glyphs or downloaded artwork. */
final class StoreIcon extends Drawable {
    static final int STORE=0,SETTINGS=1,CAR=2,REFRESH=3,CHEVRON=4,DOWNLOAD=5,FILE=6,CABLE=7,BLUETOOTH=8,LOG=9,SEARCH=10,CHECK=11,BACK=12,PLUS=13,IMPORT=14;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private final int kind;
    StoreIcon(int kind,int color){this.kind=kind;paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.7f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);}
    private void line(Canvas c,float x,float y,float a,float b){c.drawLine(x,y,a,b,paint);}
    @Override public void draw(Canvas canvas){
        Rect b=getBounds();int save=canvas.save();canvas.translate(b.left,b.top);canvas.scale(b.width()/24f,b.height()/24f);
        switch(kind){
            case STORE:canvas.drawRoundRect(4,8,20,21,2,2,paint);canvas.drawArc(8,2,16,14,180,180,false,paint);break;
            case SETTINGS:
                canvas.drawCircle(12,12,4,paint);for(int i=0;i<8;i++){double a=i*Math.PI/4;line(canvas,12+(float)Math.cos(a)*8,12+(float)Math.sin(a)*8,12+(float)Math.cos(a)*10,12+(float)Math.sin(a)*10);}break;
            case CAR:
                canvas.drawRoundRect(3,9,21,18,2,2,paint);line(canvas,5,9,7,4);line(canvas,7,4,17,4);line(canvas,17,4,19,9);line(canvas,6,18,6,21);line(canvas,18,18,18,21);line(canvas,6,13,8,13);line(canvas,16,13,18,13);break;
            case REFRESH:canvas.drawArc(4,4,20,20,40,280,false,paint);line(canvas,19,3,19,9);line(canvas,19,9,13,9);break;
            case CHEVRON:line(canvas,9,6,15,12);line(canvas,15,12,9,18);break;
            case BACK:line(canvas,15,6,9,12);line(canvas,9,12,15,18);break;
            case DOWNLOAD:line(canvas,12,3,12,15);line(canvas,7,10,12,15);line(canvas,12,15,17,10);line(canvas,4,17,4,21);line(canvas,4,21,20,21);line(canvas,20,21,20,17);break;
            case IMPORT:
                line(canvas,5,3,14,3);line(canvas,14,3,19,8);line(canvas,19,8,19,21);
                line(canvas,19,21,5,21);line(canvas,5,21,5,3);
                line(canvas,14,3,14,8);line(canvas,14,8,19,8);
                line(canvas,12,10,12,17);line(canvas,9,14,12,17);line(canvas,12,17,15,14);break;
            case FILE:canvas.drawRoundRect(5,2,19,22,2,2,paint);line(canvas,9,8,15,8);line(canvas,9,12,15,12);line(canvas,9,16,13,16);break;
            case CABLE:canvas.drawRoundRect(6,3,18,13,2,2,paint);line(canvas,9,6,9,9);line(canvas,12,6,12,9);line(canvas,15,6,15,9);line(canvas,12,13,12,21);break;
            case BLUETOOTH:line(canvas,12,2,12,22);line(canvas,12,2,18,7);line(canvas,18,7,6,17);line(canvas,12,22,18,17);line(canvas,18,17,6,7);break;
            case LOG:canvas.drawRoundRect(4,3,20,21,2,2,paint);for(int i=0;i<3;i++)line(canvas,8,8+i*4,16,8+i*4);break;
            case SEARCH:canvas.drawCircle(10,10,6,paint);line(canvas,15,15,21,21);break;
            case CHECK:line(canvas,5,12,10,17);line(canvas,10,17,20,6);break;
            case PLUS:line(canvas,12,5,12,19);line(canvas,5,12,19,12);break;
            default:canvas.drawCircle(12,12,8,paint);
        }
        canvas.restoreToCount(save);
    }
    @Override public void setAlpha(int alpha){paint.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
