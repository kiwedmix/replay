package io.github.kiwedmix.replay;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** Native Android mapping of the portfolio's graphite / cyan design tokens. */
final class ReplayUi {
    static final int BG=0xff151515, DEEP=0xff0f0f0f, WINDOW=0xff101010, BAR=0xff171717;
    static final int GRAPHITE=0xff2a2a2a, GREY=0xff414141, MID=0xff9b9b9b;
    static final int TEXT=0xfff5f5f5, INK=0xff1f1f1f, CYAN=0xff0cc8e8;
    static final int MUTED=0xffb7b7b7, LINE=0xff454545;
    static final int CARD_RADIUS=20, CONTROL_RADIUS=13, GAP=12;
    private final MainActivity host;
    private final Typeface signal, mono;
    private Appearance appearance;
    private static final int TEXT_TAG=R.id.base_text_size;
    private static final int STYLE_TAG=R.id.appearance_role;

    ReplayUi(MainActivity host, Appearance appearance) {
        this.host=host;
        this.appearance=appearance;
        signal=host.getResources().getFont(R.font.replay_signal);
        mono=host.getResources().getFont(R.font.tt2020);
    }
    int dp(int value) { return Math.round(value*host.getResources().getDisplayMetrics().density); }
    private GradientDrawable shape(int color,int line,int radius) {
        GradientDrawable g=new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); if(line!=0) g.setStroke(dp(1),line);
        return g;
    }
    private RippleDrawable clickShape(int color,int line,int radius,boolean light) {
        return new RippleDrawable(ColorStateList.valueOf(light?0x220f0f0f:alpha(appearance.accentOnDark(),0x33)),
                shape(color,line,radius),shape(0xffffffff,0,radius));
    }
    LinearLayout card(LinearLayout at, boolean inset) {
        LinearLayout l=new LinearLayout(host); l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(shape(inset?WINDOW:0xff202020,LINE,CARD_RADIUS));
        l.setPadding(dp(16),dp(14),dp(16),dp(14));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(GAP); at.addView(l,lp);
        return l;
    }
    float sp(float size) { return size * appearance.scale(); }
    void appearance(Appearance updated) { appearance=updated; }
    void resizeText(TextView view,float size) {
        view.setTag(TEXT_TAG,size); view.setTextSize(sp(size));
    }
    void applyTo(View view) {
        if(view instanceof TextView text && view.getTag(TEXT_TAG) instanceof Float size) text.setTextSize(sp(size));
        Object role=view.getTag(STYLE_TAG);
        if("primary".equals(role) && view instanceof Button b) paintButton(b,true);
        else if("secondary".equals(role) && view instanceof Button b) paintButton(b,false);
        else if("eyebrow".equals(role) && view instanceof TextView t) t.setTextColor(appearance.accentOnDark());
        else if("reader".equals(role) && view instanceof TextView t) t.setHighlightColor(alpha(appearance.accentOnDark(),0x66));
        else if("edit".equals(role) && view instanceof EditText edit) paintEdit(edit);
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) applyTo(group.getChildAt(i));
    }
    private static int alpha(int color,int a) { return (color & 0x00ffffff) | (a << 24); }
    TextView text(LinearLayout at,String value,int size,int color) {
        TextView t=new TextView(host); t.setText(value); resizeText(t,size); t.setTextColor(color);
        t.setFontFeatureSettings("kern"); t.setLineSpacing(dp(2),1.08f);
        at.addView(t,new LinearLayout.LayoutParams(-1,-2));
        return t;
    }
    TextView eyebrow(LinearLayout at,String value) {
        TextView t=text(at,value,14,appearance.accentOnDark()); t.setTag(STYLE_TAG,"eyebrow"); t.setTypeface(mono); t.setLetterSpacing(.08f);
        t.setPadding(0,dp(2),0,dp(7)); return t;
    }
    TextView title(LinearLayout at,String value,int size) {
        TextView t=text(at,value,size,TEXT); t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setPadding(0,0,0,dp(5)); return t;
    }
    void wordmark(TextView t) { t.setTypeface(signal); t.setLetterSpacing(.04f); }
    void reader(TextView t) {
        t.setTypeface(mono); t.setTextColor(TEXT); t.setHighlightColor(alpha(appearance.accentOnDark(),0x66));
        t.setTag(STYLE_TAG,"reader"); resizeText(t,19); t.setLineSpacing(dp(4),1.24f); t.setTextIsSelectable(true);
        t.setPadding(0,dp(5),0,dp(9));
    }
    Button button(LinearLayout at,String label,Runnable task,boolean primary) {
        Button b=new Button(host);
        b.setText(label); b.setAllCaps(false); resizeText(b,14);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinimumHeight(dp(48)); b.setMinHeight(dp(48)); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(13),dp(8),dp(13),dp(8)); b.setStateListAnimator(null);
        b.setTag(STYLE_TAG,primary?"primary":"secondary");
        paintButton(b,primary);
        b.setOnClickListener(v->task.run()); b.setFocusable(true);
        boolean horizontal=at.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(horizontal?-2:-1,-2);
        if(horizontal) lp.rightMargin=dp(6); else lp.topMargin=dp(7);
        at.addView(b,lp); return b;
    }
    private void paintButton(Button b,boolean primary) {
        b.setTextColor(ColorStateList.valueOf(primary?appearance.onAccent():TEXT));
        b.setBackground(clickShape(primary?appearance.accent():GRAPHITE,primary?0:LINE,CONTROL_RADIUS,primary));
    }
    Button equalButton(LinearLayout at,String label,Runnable task,boolean primary) {
        Button b=button(at,label,task,primary);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)b.getLayoutParams();
        lp.width=0; lp.weight=1; b.setLayoutParams(lp); return b;
    }
    void edit(EditText v) {
        v.setTextColor(TEXT); v.setHintTextColor(MUTED); resizeText(v,16); v.setTag(STYLE_TAG,"edit");
        v.setHighlightColor(alpha(appearance.accentOnDark(),0x66)); v.setMinHeight(dp(48));
        v.setPadding(dp(13),dp(10),dp(13),dp(10));
        paintEdit(v);
    }
    private void paintEdit(EditText v) {
        v.setHighlightColor(alpha(appearance.accentOnDark(),0x66));
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},shape(WINDOW,appearance.accentOnDark(),CONTROL_RADIUS));
        background.addState(new int[]{},shape(WINDOW,LINE,CONTROL_RADIUS));
        v.setBackground(background);
    }
    void spinner(Spinner s) {
        s.setBackground(shape(WINDOW,LINE,CONTROL_RADIUS)); s.setPopupBackgroundDrawable(shape(BAR,LINE,CONTROL_RADIUS));
        s.setPadding(dp(9),dp(4),dp(9),dp(4)); s.setMinimumHeight(dp(48));
    }
    Drawable deck() { return new Deck(); }

    private final class Deck extends Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas c) {
            Rect r=getBounds(); if(r.isEmpty()) return;
            RectF box=new RectF(r);
            Path clip=new Path(); clip.addRoundRect(box,dp(CARD_RADIUS),dp(CARD_RADIUS),Path.Direction.CW);
            int save=c.save(); c.clipPath(clip);
            c.drawColor(0xff242424);
            p.setShader(new RadialGradient(r.left,r.bottom,Math.max(1,r.width()*.88f),
                    new int[]{alpha(appearance.accent(),0x30),alpha(appearance.accent(),0x10),alpha(appearance.accent(),0)},new float[]{0f,.45f,1f},Shader.TileMode.CLAMP));
            c.drawRect(box,p); p.setShader(null);
            p.setColor(0x24f5f5f5);
            for(int y=r.top+dp(12);y<r.bottom;y+=dp(22)) for(int x=r.left+dp(12);x<r.right;x+=dp(22)) c.drawCircle(x,y,dp(1),p);
            c.restoreToCount(save);
            p.setColor(LINE); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1));
            box.inset(.5f,.5f); c.drawRoundRect(box,dp(CARD_RADIUS),dp(CARD_RADIUS),p); p.setStyle(Paint.Style.FILL);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
