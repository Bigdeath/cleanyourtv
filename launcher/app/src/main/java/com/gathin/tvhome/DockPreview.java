package com.gathin.tvhome;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Scaled Home preview. No wallpaper network downloads or retained full-size bitmaps. */
final class DockPreview extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final int columns;
    private final boolean title, names;
    private int position, opacity;
    DockPreview(Context c, Config cfg, int pos, int alpha) {
        super(c);
        columns = Math.max(1, Math.min(7, cfg.columns));
        title = cfg.dockRow && cfg.dockTitle;
        names = cfg.alwaysShowNames || !cfg.dockRow;
        update(pos, alpha);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void update(int pos, int alpha) { position=pos; opacity=alpha; invalidate(); }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float scale = Math.min(getWidth()/320f, getHeight()/180f);
        if (scale <= 0) return;
        c.save();
        c.translate((getWidth()-320*scale)/2, (getHeight()-180*scale)/2);
        c.scale(scale,scale);
        c.clipRect(0,0,320,180);
        Bitmap b = WallpaperPlayer.previewBitmap();
        if (b != null && (b.getConfig()!=Bitmap.Config.HARDWARE || c.isHardwareAccelerated())) {
            float s=Math.max(320f/b.getWidth(),180f/b.getHeight());
            float x=(320-b.getWidth()*s)/2, y=(180-b.getHeight()*s)/2;
            p.setColor(Color.WHITE);
            c.drawBitmap(b,null,new RectF(x,y,x+b.getWidth()*s,y+b.getHeight()*s),p);
        } else {
            p.setShader(new LinearGradient(0,0,320,180,0xFF35566E,0xFF8A8175,Shader.TileMode.CLAMP));
            c.drawRect(0,0,320,180,p);
            p.setShader(null);
        }
        p.setColor(Color.WHITE); p.setTextSize(15);
        c.drawText("12:34",12,20,p); p.setTextSize(7);
        c.drawText("App-Bibliothek    Einstellungen",207,17,p);
        float cell=284f/columns;
        float tileW=Math.min(53f,cell-5), tileH=tileW*0.56f;
        int min=title?38:32;
        int mid=Math.round(90-tileH/2);
        int max=Math.round(179-tileH-(names?11:3));
        int top=position<=50
                ? DockLayout.position(position*2,min,mid)
                : DockLayout.position((position-50)*2,mid,max);
        if(title) {p.setColor(Color.WHITE);p.setTextSize(6);c.drawText("SmartTube",18,top-6,p);}
        p.setColor((DockLayout.alpha(opacity)<<24)|0x141416);
        c.drawRoundRect(12,top-3,308,top+tileH+(names?11:3),5,5,p);
        String[] labels={"SmartTube","Plex","Prime","ARD","Twitch","TV","Spotify"};
        int[] colors={0xffad3535,0xff292929,0xff266b91,0xff225ba0,0xff6742ad,0xff405d65,0xff267443};
        for(int i=0;i<columns;i++){
            float x=18+cell*i+(cell-tileW)/2;
            p.setColor(colors[i]);c.drawRoundRect(x,top,x+tileW,top+tileH,3,3,p);
            p.setColor(Color.WHITE);p.setTextSize(Math.min(7,tileW/8));
            c.drawText(labels[i],x+3,top+tileH/2+2,p);
            if(names){p.setTextSize(6);c.drawText(labels[i],x+2,top+tileH+7,p);}
        }
        c.restore();
    }
}
