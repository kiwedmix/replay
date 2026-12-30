package io.github.kiwedmix.replay;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.*;
import android.view.*;
import android.widget.*;

/** Native Android mapping of the portfolio's graphite / cyan design tokens. */
final class ReplayUi {
    static final int BG=0xff050708, DEEP=0xff070b0e, WINDOW=0xff11181b, BAR=0xff141e22;
    static final int GRAPHITE=0xff2a2a2a, GREY=0xff414141, MID=0xff9b9b9b;
    static final int TEXT=0xfff5f5f5, INK=0xff1f1f1f, CYAN=0xff0cc8e8;
    static final int MUTED=0xffc2c7ca, LINE=0xff425059;
    static final int CARD_RADIUS=20, CONTROL_RADIUS=13, GAP=12, TILE_PADDING=12, CARD_PADDING=16, CARD_VERTICAL=14;
    static final int GRID_GAP=10, ROW_GAP=6, FIELD_GAP=8, CONTROL_HEIGHT=48, DIALOG_PADDING=20, CHROME_PADDING=10;
    static final int BODY_TEXT=16, LABEL_TEXT=14, BUTTON_TEXT=14, READER_TEXT=19;
    private static final int NAV_RADIUS=26;
    private final MainActivity host;
    private final Typeface signal, mono;
    private Appearance appearance;
    private Typeface reading;
    private static final int TEXT_TAG=R.id.base_text_size, COLOR_TAG=R.id.base_text_color;
    private static final int STYLE_TAG=R.id.appearance_role;

    ReplayUi(MainActivity host, Appearance appearance) {
        this.host=host;
        this.appearance=appearance;
        signal=host.getResources().getFont(R.font.replay_signal);
        mono=host.getResources().getFont(R.font.tt2020);
        reading=mono;
    }
    int dp(int value) { return Math.round(value*host.getResources().getDisplayMetrics().density); }
    private GradientDrawable shape(int color,int line,int radius) {
        GradientDrawable g=new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); if(line!=0) g.setStroke(dp(1),line);
        return g;
    }
    private static final int SURFACE_CARD=0,SURFACE_CHROME=1,SURFACE_FIELD=2,SURFACE_DIALOG=3,SURFACE_HEADER=4,SURFACE_COMPOSER=5,SURFACE_COMPOSER_CHROME=6;
    private BitmapShader frostGrain,backdropNoise,backdropDither;
    private final Paint noisePaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    // Two fixed monochrome fields, not animation: luminance-relative craft grain,
    // then a fine signed dither at screen-pixel scale. Overlay is centred at neutral
    // grey, so the upper shadow stays dark instead of becoming a grey veil.
    void drawBackdropNoise(Canvas canvas,Rect bounds){
        if(backdropNoise==null){
            final int size=257;Bitmap tile=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);int[] px=new int[size*size];
            java.util.Random random=new java.util.Random(0x43524146544cL);
            for(int i=0;i<px.length;i++){
                int v=128+random.nextInt(89)-44;px[i]=Color.rgb(v,v,v);
            }
            tile.setPixels(px,0,size,0,0,size,size);
            backdropNoise=new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
            Matrix scale=new Matrix();float grainSize=Math.max(1f,host.getResources().getDisplayMetrics().density*.60f);
            scale.setScale(grainSize,grainSize);backdropNoise.setLocalMatrix(scale);
        }
        if(backdropDither==null){
            final int size=131;Bitmap tile=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);int[] px=new int[size*size];
            java.util.Random random=new java.util.Random(0x444954484552L);
            for(int i=0;i<px.length;i++){
                int a=1+random.nextInt(5);px[i]=(a<<24)|(random.nextBoolean()?0x00ffffff:0);
            }
            tile.setPixels(px,0,size,0,0,size,size);
            backdropDither=new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
        }
        noisePaint.setFilterBitmap(false);
        noisePaint.setShader(backdropNoise);noisePaint.setAlpha(224);noisePaint.setBlendMode(BlendMode.OVERLAY);
        canvas.drawRect(bounds,noisePaint);
        noisePaint.setBlendMode(null);noisePaint.setAlpha(255);noisePaint.setShader(backdropDither);
        canvas.drawRect(bounds,noisePaint);noisePaint.setShader(null);
    }
    private BitmapShader grain(){
        if(frostGrain==null){
            final int size=48;Bitmap tile=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);int[] px=new int[size*size];
            java.util.Random random=new java.util.Random(0x5245504cL);
            for(int i=0;i<px.length;i++){int v=random.nextInt(13);px[i]=(v<<24)|(random.nextBoolean()?0x00ffffff:0x000000);}
            tile.setPixels(px,0,size,0,0,size,size);frostGrain=new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
        }
        return frostGrain;
    }
    private void drawGrain(Canvas canvas,RectF rect,Paint paint,int strength){
        Paint.Style previous=paint.getStyle();paint.setStyle(Paint.Style.FILL);paint.setShader(grain());paint.setAlpha(strength);canvas.drawRect(rect,paint);paint.setShader(null);paint.setAlpha(255);paint.setStyle(previous);
    }
    private Drawable glass(Appearance palette,int radius,boolean inset,boolean fresh) {
        return new FrostedSurface(palette,radius,inset,fresh,SURFACE_CARD,0);
    }
    private Drawable fieldGlass(Appearance palette,int radius,int edge){return new FrostedSurface(palette,radius,true,false,SURFACE_FIELD,edge);}
    private final class FrostedSurface extends Drawable {
        final Appearance palette;final int radius,kind,edge;
        final boolean inset,fresh;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
        RenderNode blurNode;int blurWidth=-1,blurHeight=-1;
        FrostedSurface(Appearance palette,int radius,boolean inset,boolean fresh,int kind,int edge){this.palette=palette;this.radius=radius;this.inset=inset;this.fresh=fresh;this.kind=kind;this.edge=palette.color(edge);}
        private void haze(Canvas canvas,RectF box){
            // A diffuse angled highlight is the only layer blurred; text and controls remain sharp.
            boolean header=kind==SURFACE_HEADER,composer=kind==SURFACE_COMPOSER||kind==SURFACE_COMPOSER_CHROME;
            int tint=header?Appearance.mix(palette.glassSide(-1),palette.upperShade(),70):palette.glassSide(-1),cool=header?Appearance.mix(palette.glassSide(1),palette.upperShade(),55):palette.glassSide(1);
            int opacity=header?0x32:composer?0x22:0x50;
            paint.setShader(new RadialGradient(box.left+box.width()*.22f,box.top,Math.max(1,box.width()*.8f),
                new int[]{alpha(tint,opacity),alpha(cool,opacity/3),alpha(cool,0)},new float[]{0f,.45f,1f},Shader.TileMode.CLAMP));
            canvas.drawRect(box,paint);paint.setShader(null);
        }
        private void nativeHaze(Canvas canvas,RectF rect){
            // RenderEffect on a decorative RenderNode avoids blurring descendants or the reader.
            if(!canvas.isHardwareAccelerated()){haze(canvas,rect);return;}
            int w=Math.round(rect.width()),h=Math.round(rect.height());if(w<=0||h<=0)return;
            if(blurNode==null||w!=blurWidth||h!=blurHeight){
                blurNode=new RenderNode("Replay frosted underlay");blurNode.setPosition(0,0,w,h);
                Canvas recording=blurNode.beginRecording(w,h);haze(recording,new RectF(0,0,w,h));blurNode.endRecording();
                blurNode.setRenderEffect(RenderEffect.createBlurEffect(dp(9),dp(9),Shader.TileMode.CLAMP));blurWidth=w;blurHeight=h;
            }
            int save=canvas.save();canvas.translate(rect.left,rect.top);canvas.drawRenderNode(blurNode);canvas.restoreToCount(save);
        }
        @Override public void draw(Canvas canvas){
            Rect r=getBounds();if(r.isEmpty())return;paint.setAlpha(255);paint.setStyle(Paint.Style.FILL);
            RectF box=new RectF(r);Path clip=new Path();float corner=dp(radius);clip.addRoundRect(box,corner,corner,Path.Direction.CW);
            int save=canvas.save();canvas.clipPath(clip);
            int upper=palette.glassCard(inset,fresh),lower=palette.glassCard(true,fresh);
            boolean header=kind==SURFACE_HEADER,composer=kind==SURFACE_COMPOSER||kind==SURFACE_COMPOSER_CHROME;
            if(!composer){upper=Appearance.mix(upper,palette.upperShade(),header?70:28);if(header)lower=Appearance.mix(lower,palette.upperShade(),55);}
            int topAlpha=header||kind==SURFACE_CHROME?0xb8:kind==SURFACE_FIELD?0xe0:kind==SURFACE_DIALOG?0xf0:kind==SURFACE_COMPOSER?0x72:kind==SURFACE_COMPOSER_CHROME?0x60:0xb0;
            int lowerAlpha=header||kind==SURFACE_CHROME?0x9c:kind==SURFACE_FIELD?0xc8:kind==SURFACE_DIALOG?0xe0:kind==SURFACE_COMPOSER?0x52:kind==SURFACE_COMPOSER_CHROME?0x42:0x88;
            paint.setShader(new LinearGradient(box.left,box.top,box.right,box.bottom,new int[]{alpha(upper,topAlpha),alpha(lower,lowerAlpha)},null,Shader.TileMode.CLAMP));canvas.drawRect(box,paint);paint.setShader(null);
            if(kind==SURFACE_CHROME||kind==SURFACE_HEADER||kind==SURFACE_COMPOSER_CHROME)nativeHaze(canvas,box);else haze(canvas,box);
            // A gentle upper-edge reflection, independent of the ambient screen glow.
            paint.setShader(new LinearGradient(box.left,box.top,box.left,box.bottom,new int[]{header?0x08ffffff:composer?0x07ffffff:0x0dffffff,0x03ffffff,0x00ffffff},new float[]{0f,.22f,1f},Shader.TileMode.CLAMP));canvas.drawRect(box,paint);paint.setShader(null);
            // Last fill pass breaks up quantized gradient levels too.
            drawGrain(canvas,box,paint,kind==SURFACE_CHROME||header?210:kind==SURFACE_FIELD||composer?120:165);
            canvas.restoreToCount(save);
            box.inset(dp(1)*.5f,dp(1)*.5f);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));
            paint.setColor(edge!=0?edge:alpha(palette.glassEdge(fresh),fresh?0xa9:kind==SURFACE_CHROME||header?0x88:0x60));canvas.drawRoundRect(box,corner,corner,paint);paint.setStyle(Paint.Style.FILL);
        }
        @Override public void getOutline(Outline outline){outline.setRoundRect(getBounds(),dp(radius));}
        @Override public void setAlpha(int a){}
        @Override public void setColorFilter(ColorFilter f){}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    void chrome(View view,boolean header){
        view.setTag(STYLE_TAG,header?"glassHeader":"glassFooter");
        view.setBackground(new FrostedSurface(appearance,header?CARD_RADIUS:NAV_RADIUS,false,false,header?SURFACE_HEADER:SURFACE_CHROME,0));
    }
    void composerChrome(View view){view.setTag(STYLE_TAG,"composerChrome");view.setBackground(new FrostedSurface(appearance,NAV_RADIUS,false,false,SURFACE_COMPOSER_CHROME,0));}
    Drawable glassPreview(Appearance palette){return glass(palette,CARD_RADIUS,false,true);}
    Drawable sceneBackground(){return new GlassBackdrop();}
    private final class GlassBackdrop extends Drawable {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
        final CornerGlow glow=new CornerGlow();
        private void radial(Canvas canvas,Rect r,float x,float y,float radius,int color,int opacity){
            paint.setShader(new RadialGradient(x,y,Math.max(1,radius),new int[]{alpha(color,opacity),alpha(color,0)},null,Shader.TileMode.CLAMP));
            canvas.drawRect(r,paint);
        }
        @Override public void draw(Canvas canvas){
            Rect r=getBounds();if(r.isEmpty())return;
            float w=r.width(),h=r.height();
            paint.setShader(new LinearGradient(r.left,r.top,r.left,r.bottom,new int[]{appearance.glassTop(),appearance.glassMid(),appearance.glassBottom()},new float[]{0f,.5f,1f},Shader.TileMode.CLAMP));canvas.drawRect(r,paint);
            radial(canvas,r,r.left+w*.5f,r.bottom+h*.02f,Math.max(w,h)*.80f,appearance.glassGlow(),0xee);
            radial(canvas,r,r.left-w*.05f,r.top+h*.69f,Math.max(w,h)*.65f,appearance.glassSide(-1),0x6a);
            radial(canvas,r,r.right+w*.05f,r.top+h*.69f,Math.max(w,h)*.65f,appearance.glassSide(1),0x6a);
            radial(canvas,r,r.left,r.bottom,Math.max(w,h)*.37f,appearance.glassCorner(-1),0x38);
            radial(canvas,r,r.right,r.bottom,Math.max(w,h)*.37f,appearance.glassCorner(1),0x48);paint.setShader(null);
            int shade=appearance.upperShade();
            // Shade only the upper half, fading into the existing lower atmosphere before the symmetric edge light.
            paint.setShader(new LinearGradient(r.left,r.top,r.left,r.bottom,new int[]{alpha(shade,0xf5),alpha(shade,0xf2),alpha(shade,0xd7),alpha(shade,0x80),alpha(shade,0)},new float[]{0f,.36f,.48f,.56f,.69f},Shader.TileMode.CLAMP));canvas.drawRect(r,paint);paint.setShader(null);
            glow.setBounds(r);glow.draw(canvas);
            // Dither the fully composited gradient, including both lower glows.
            drawBackdropNoise(canvas,r);
        }
        @Override public void setAlpha(int a){}
        @Override public void setColorFilter(ColorFilter f){}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    Drawable bottomGlow(){return new CornerGlow();}
    private final class CornerGlow extends Drawable {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
        private void ellipse(Canvas canvas,RectF box,float x,float y,float rx,float ry,int[] colors,float[] stops){
            RadialGradient gradient=new RadialGradient(0,0,1,colors,stops,Shader.TileMode.CLAMP);
            Matrix transform=new Matrix();transform.setScale(Math.max(1,rx),Math.max(1,ry));transform.postTranslate(x,y);gradient.setLocalMatrix(transform);
            paint.setShader(gradient);canvas.drawRect(box,paint);paint.setShader(null);
        }
        @Override public void draw(Canvas canvas){
            Rect r=getBounds();if(r.isEmpty())return;
            drawCorner(canvas,r,-1);drawCorner(canvas,r,1);
        }
        private void drawCorner(Canvas canvas,Rect r,int side){
            float w=r.width(),h=r.height();
            // The broad off-canvas light and feathered elliptic cutout leave a corner crescent,
            // rather than a luminous stripe spanning the whole bottom of the screen.
            int middle=appearance.toneHsl(appearance.hue(),.92,.68),right=appearance.toneHsl(appearance.hue()+side*20,.88,.57);
            int saved=canvas.save();
            if(side<0)canvas.scale(-1f,1f,r.exactCenterX(),r.exactCenterY());
            // Each crescent owns exactly one half. Both fade through the shared central hue,
            // so the mirrored rims meet without doubling brightness at the center seam.
            canvas.clipRect(r.exactCenterX(),r.top,r.right,r.bottom);
            float reach=Math.min(w*.90f,h*.65f), corner=Math.min(dp(30),reach*.20f);
            RectF pool=new RectF(r.right-reach*1.1f,r.bottom-reach*1.1f,r.right,r.bottom);
            int layer=canvas.saveLayer(pool,null);
            ellipse(canvas,pool,r.right+reach*.03f,r.bottom+reach*.02f,reach*.90f,reach*.73f,
                    new int[]{alpha(right,0x84),alpha(middle,0x42),alpha(middle,0)},new float[]{0f,.46f,1f});
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            ellipse(canvas,pool,r.right-reach*.55f,r.bottom-reach*.49f,reach*.73f,reach*.64f,
                    new int[]{0xffffffff,0xfaffffff,0x00ffffff},new float[]{0f,.78f,1f});
            paint.setXfermode(null);canvas.restoreToCount(layer);
            Path rim=new Path();rim.moveTo(r.right-reach,r.bottom-dp(1));
            rim.lineTo(r.right-corner,r.bottom-dp(1));rim.quadTo(r.right-dp(1),r.bottom-dp(1),r.right-dp(1),r.bottom-corner);
            rim.lineTo(r.right-dp(1),r.bottom-reach*.72f);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
            for(int i=0;i<4;i++){int opacity=new int[]{0x12,0x25,0x55,0xd0}[i];paint.setStrokeWidth(dp(new int[]{24,12,5,1}[i]));
                paint.setShader(new RadialGradient(r.right-dp(3),r.bottom-dp(3),Math.max(1,reach),new int[]{alpha(right,opacity),alpha(middle,opacity/2),alpha(middle,0)},new float[]{0f,.48f,1f},Shader.TileMode.CLAMP));canvas.drawPath(rim,paint);}
            paint.setShader(null);paint.setStyle(Paint.Style.FILL);canvas.restoreToCount(saved);
        }
        @Override public void setAlpha(int a){}
        @Override public void setColorFilter(ColorFilter f){}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private RippleDrawable clickShape(int color,int line,int radius,boolean light) {
        return new RippleDrawable(ColorStateList.valueOf(light?0x220f0f0f:alpha(appearance.accentOnDark(),0x33)),
                shape(color,line,radius),shape(0xffffffff,0,radius));
    }
    LinearLayout card(LinearLayout at, boolean inset) {
        LinearLayout l=new LinearLayout(host); l.setOrientation(LinearLayout.VERTICAL);
        l.setTag(STYLE_TAG,inset?"glassInset":"glassCard");l.setBackground(glass(appearance,CARD_RADIUS,inset,false));
        l.setPadding(dp(CARD_PADDING),dp(CARD_VERTICAL),dp(CARD_PADDING),dp(CARD_VERTICAL));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(GAP); at.addView(l,lp);
        return l;
    }
    Typeface bookTypeface() { return mono; }
    void readTypeface(Typeface face) { reading=face; }
    float sp(float size) { return size * appearance.scale(); }
    void appearance(Appearance updated) { appearance=updated; }
    int color(int base){return appearance.color(base);}
    void staticColor(TextView view,int base){view.setTag(COLOR_TAG,base);view.setTextColor(color(base));}
    void resizeText(TextView view,float size) {
        view.setTag(TEXT_TAG,size); view.setTextSize(sp(size));
    }
    void applyTo(View view) {
        if(view instanceof TextView text && view.getTag(TEXT_TAG) instanceof Float size){text.setTextSize(sp(size));if(headerChild(text))centerHeader(text);}
        if(view instanceof TextView text && view.getTag(COLOR_TAG) instanceof Integer base)text.setTextColor(color(base));
        if(view instanceof Switch toggle)switchPalette(toggle,appearance);
        if(view instanceof CheckBox check)check.setButtonTintList(controlTint(appearance));
        if(view instanceof Spinner spinner)paintSpinner(spinner);
        Object role=view.getTag(STYLE_TAG);
        if("primary".equals(role) && view instanceof Button b) paintButton(b,true);
        else if("secondary".equals(role) && view instanceof Button b) paintButton(b,false);
        else if(("eyebrow".equals(role) || "accentText".equals(role)) && view instanceof TextView t) {
            t.setTextColor(appearance.accentOnDark());
            if("eyebrow".equals(role)) t.setTypeface(signal);
        }
        else if("glassCard".equals(role)) view.setBackground(glass(appearance,CARD_RADIUS,false,false));
        else if("glassInset".equals(role)) view.setBackground(glass(appearance,CARD_RADIUS,true,false));
        else if("glassBubble".equals(role)) view.setBackground(glass(appearance,CONTROL_RADIUS,false,false));
        else if("glassNav".equals(role)||"glassFooter".equals(role)) view.setBackground(new FrostedSurface(appearance,NAV_RADIUS,false,false,SURFACE_CHROME,0));
        else if("glassHeader".equals(role)) view.setBackground(new FrostedSurface(appearance,CARD_RADIUS,false,false,SURFACE_HEADER,0));
        else if("composerChrome".equals(role)) composerChrome(view);
        else if("glassDeck".equals(role)) view.setBackground(deck());
        else if("activeOutline".equals(role)) paintsActiveOutline(view,CONTROL_RADIUS);
        else if("activeCardOutline".equals(role)) paintsActiveOutline(view,CARD_RADIUS);
        else if("newProseAccent".equals(role)) paintNewProseAccent(view);
        else if("reader".equals(role) && view instanceof TextView t) {
            t.setHighlightColor(alpha(appearance.accentOnDark(),0x66)); t.setTypeface(reading);
        }
        else if("edit".equals(role) && view instanceof EditText edit) paintEdit(edit);
        else if("composerEdit".equals(role)&&view instanceof EditText edit) paintComposer(edit);
        else if("navSlider".equals(role)) navSlider(view);
        else if("compactAccentIcon".equals(role) && view instanceof ImageButton compact){compact.setBackground(new InsetDrawable(primaryBackground(CONTROL_RADIUS),dp(5)));if(compact.getDrawable() instanceof PixelGlyph p)p.recolor(appearance.onAccent());}
        else if("accentIcon".equals(role) && view instanceof ImageButton accent){accent.setBackground(primaryBackground(CONTROL_RADIUS));if(accent.getDrawable() instanceof PixelGlyph p)p.recolor(appearance.onAccent());}
        else if(view instanceof ImageButton icon && ("navOn".equals(role)||"navOff".equals(role)))
            navGlyph(icon,"navOn".equals(role));
        else if(view instanceof ImageButton icon && icon.getDrawable() instanceof PixelGlyph p) p.recolor(p.glyph==Glyph.INSERT?TEXT:appearance.accentOnDark());
        if(view.getBackground() instanceof GlassBackdrop) view.invalidate();
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) applyTo(group.getChildAt(i));
    }
    void accentText(TextView view) {
        view.setTag(STYLE_TAG,"accentText");
        view.setTextColor(appearance.accentOnDark());
    }
    void activeOutline(View view) { activeOutline(view,CONTROL_RADIUS); }
    void activeOutline(View view,int radius) {
        view.setTag(STYLE_TAG,radius==CARD_RADIUS?"activeCardOutline":"activeOutline");
        paintsActiveOutline(view,radius);
    }
    private void paintsActiveOutline(View view,int radius) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(alpha(appearance.accentOnDark(),0x29)),new FrostedSurface(appearance,radius,false,true,SURFACE_CARD,appearance.accentOnDark()),shape(0xffffffff,0,radius)));
    }
    void newProseAccent(View bubble) {
        bubble.setTag(STYLE_TAG,"newProseAccent");
        paintNewProseAccent(bubble);
    }
    private void paintNewProseAccent(View bubble) {
        int accent=appearance.accentOnDark();
        bubble.setBackground(glass(appearance,CARD_RADIUS,false,true));
    }
    private static int mixOpaque(int base,int tint,int percent) {
        int rest=100-percent;
        return Color.rgb((Color.red(base)*rest+Color.red(tint)*percent)/100,
                (Color.green(base)*rest+Color.green(tint)*percent)/100,
                (Color.blue(base)*rest+Color.blue(tint)*percent)/100);
    }
    private static int alpha(int color,int a) { return (color & 0x00ffffff) | (a << 24); }
    TextView text(LinearLayout at,String value,int size,int color) {
        TextView t=new TextView(host); t.setText(value); resizeText(t,size); staticColor(t,color);
        t.setFontFeatureSettings("kern"); t.setLineSpacing(dp(2),1.08f);
        at.addView(t,new LinearLayout.LayoutParams(-1,-2));
        return t;
    }
    enum Heading {
        SCREEN(48), NAV(38), CARD(34), SECTION(26);
        final int sp;
        Heading(int sp) { this.sp=sp; }
    }
    void heading(TextView view,Heading level) {
        resizeText(view,level.sp);view.setIncludeFontPadding(false);
        view.setTypeface(signal);
        view.setLetterSpacing(level==Heading.SECTION?.06f:.025f);
        view.setLineSpacing(dp(2),1.08f);
        view.setAccessibilityHeading(true);
    }
    private boolean headerChild(TextView view){return view.getParent() instanceof View v&&"glassHeader".equals(v.getTag(STYLE_TAG));}
    void centerHeader(TextView view){
        view.setIncludeFontPadding(false);
        String glyphs=view.getText().toString().replace("\n"," ");
        if(glyphs.isBlank())return;
        Rect bounds=new Rect();Paint.FontMetricsInt fm=view.getPaint().getFontMetricsInt();view.getPaint().getTextBounds(glyphs,0,glyphs.length(),bounds);
        float shift=(fm.ascent+fm.descent-bounds.top-bounds.bottom)*.5f;
        view.setTranslationY(Math.max(-dp(4),Math.min(dp(4),shift)));
    }
    void scaleText(View view,float scale){
        if(view instanceof TextView text&&view.getTag(TEXT_TAG) instanceof Float base){text.setTextSize(base*scale);if(headerChild(text))centerHeader(text);}
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)scaleText(group.getChildAt(i),scale);
    }
    TextView eyebrow(LinearLayout at,String value) {
        TextView t=text(at,value,Heading.SECTION.sp,appearance.accentOnDark());
        heading(t,Heading.SECTION); t.setTag(STYLE_TAG,"eyebrow");
        t.setPadding(0,dp(2),0,dp(7)); return t;
    }
    TextView title(LinearLayout at,String value,Heading level) {
        TextView t=text(at,value,level.sp,TEXT); heading(t,level);
        t.setPadding(0,0,0,dp(5)); return t;
    }
    /** Parse only the presentation. Drafts, model inputs and exports keep their original text. */
    void reader(TextView t,boolean formattingEnabled) {
        StoryMarkup.Styled parsed=StoryMarkup.parse(t.getText().toString());
        if (formattingEnabled && !parsed.spans().isEmpty()) {
            SpannableString display=new SpannableString(parsed.text());
            for (var span : parsed.spans()) {
                Object style=switch (span.kind()) {
                    case BOLD -> new StyleSpan(Typeface.BOLD);
                    case HEADING -> {
                        display.setSpan(new RelativeSizeSpan(1.14f),span.start(),span.end(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        yield new StyleSpan(Typeface.BOLD);
                    }
                    case ITALIC -> new StyleSpan(Typeface.ITALIC);
                    case STRIKE -> new StrikethroughSpan();
                    case CODE -> new TypefaceSpan("monospace");
                    case QUOTE -> new QuoteSpan(appearance.accentOnDark(),dp(2),dp(8));
                };
                display.setSpan(style,span.start(),span.end(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            t.setText(display,TextView.BufferType.SPANNABLE);
        } else {
            t.setText(parsed.text());
        }
        reader(t);
    }

    void reader(TextView t) {
        t.setTypeface(reading); t.setTextColor(TEXT); t.setHighlightColor(alpha(appearance.accentOnDark(),0x66));
        t.setTag(STYLE_TAG,"reader"); resizeText(t,READER_TEXT); t.setLineSpacing(dp(4),1.24f); t.setTextIsSelectable(true);
        t.setPadding(0,dp(5),0,dp(9));
    }
    Button button(LinearLayout at,String label,Runnable task,boolean primary) {
        Button b=new Button(host);
        b.setText(label); b.setAllCaps(false); resizeText(b,BUTTON_TEXT);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinimumHeight(dp(CONTROL_HEIGHT)); b.setMinHeight(dp(CONTROL_HEIGHT)); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(13),dp(8),dp(13),dp(8)); b.setStateListAnimator(null);
        b.setTag(STYLE_TAG,primary?"primary":"secondary");
        paintButton(b,primary);
        b.setOnClickListener(v->task.run()); b.setFocusable(true);
        boolean horizontal=at.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(horizontal?-2:-1,-2);
        if(horizontal) lp.rightMargin=dp(ROW_GAP); else lp.topMargin=dp(FIELD_GAP);
        at.addView(b,lp); return b;
    }
    private void paintButton(Button b,boolean primary) {
        b.setTextColor(ColorStateList.valueOf(primary?appearance.onAccent():TEXT));
        if(primary)b.setBackground(primaryBackground(CONTROL_RADIUS));else b.setBackground(new RippleDrawable(ColorStateList.valueOf(alpha(appearance.accentOnDark(),0x29)),new FrostedSurface(appearance,CONTROL_RADIUS,false,false,SURFACE_FIELD,alpha(appearance.glassEdge(false),0x88)),shape(0xffffffff,0,CONTROL_RADIUS)));
    }
    private RippleDrawable primaryBackground(int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{appearance.primaryStop(-10),appearance.accent(),appearance.primaryStop(10)});
        g.setCornerRadius(dp(radius));Drawable sheen=new Drawable(){final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);public void draw(Canvas c){RectF box=new RectF(getBounds());Path clip=new Path();clip.addRoundRect(box,dp(radius),dp(radius),Path.Direction.CW);int save=c.save();c.clipPath(clip);drawGrain(c,box,p,80);c.restoreToCount(save);}public void setAlpha(int a){}public void setColorFilter(ColorFilter f){}public int getOpacity(){return PixelFormat.TRANSLUCENT;}};return new RippleDrawable(ColorStateList.valueOf(0x220f0f0f),new LayerDrawable(new Drawable[]{g,sheen}),shape(0xffffffff,0,radius));
    }
    ImageButton accentIcon(LinearLayout at,Glyph glyph,String description,Runnable click){
        ImageButton b=icon(at,glyph,description,22,48,48,click);b.setTag(STYLE_TAG,"accentIcon");b.setBackground(primaryBackground(CONTROL_RADIUS));if(b.getDrawable() instanceof PixelGlyph p)p.recolor(appearance.onAccent());return b;
    }
    ImageButton compactAccentIcon(LinearLayout at,Glyph glyph,String description,Runnable click){
        ImageButton b=icon(at,glyph,description,16,48,48,click);b.setTag(STYLE_TAG,"compactAccentIcon");
        b.setBackground(new InsetDrawable(primaryBackground(CONTROL_RADIUS),dp(5)));if(b.getDrawable() instanceof PixelGlyph p)p.recolor(appearance.onAccent());return b;
    }
    void folderCount(FrameLayout at,int count){
        View silhouettes=new View(host){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){
                float w=getWidth(),h=getHeight(),cardW=Math.min(w*.55f,h*.62f),cardH=cardW*4f/3;
                if(cardW<=0||cardH<=0)return;
                int total=Math.min(3,count);for(int i=0;i<total;i++){
                    float offset=(i-(total-1)/2f),cx=w*.5f+offset*cardW*.25f,cy=h*.5f+Math.abs(offset)*dp(2);
                    RectF card=new RectF(cx-cardW*.5f,cy-cardH*.5f,cx+cardW*.5f,cy+cardH*.5f);
                    int save=c.save();c.rotate(offset*12,cx,cy);p.setStyle(Paint.Style.FILL);p.setColor(alpha(appearance.accentOnDark(),0x24));c.drawRoundRect(card,dp(CONTROL_RADIUS),dp(CONTROL_RADIUS),p);
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1));p.setColor(alpha(appearance.accentOnDark(),0x62));c.drawRoundRect(card,dp(CONTROL_RADIUS),dp(CONTROL_RADIUS),p);c.restoreToCount(save);
                }
            }
        };
        silhouettes.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);at.addView(silhouettes,new FrameLayout.LayoutParams(-1,-1));
        TextView number=new TextView(host);number.setText(Integer.toString(count));number.setTypeface(signal);accentText(number);number.setGravity(Gravity.CENTER);number.setIncludeFontPadding(false);number.setMaxLines(1);number.setHorizontallyScrolling(false);number.setEllipsize(android.text.TextUtils.TruncateAt.END);number.setShadowLayer(dp(3),0,dp(1),color(0x99050708));number.setContentDescription(String.format(java.util.Locale.ROOT,host.tr("Новелл: %d"),count));
        number.setAutoSizeTextTypeUniformWithConfiguration(Math.max(18,Math.round(24*appearance.scale())),Math.max(24,Math.round(82*appearance.scale())),1,android.util.TypedValue.COMPLEX_UNIT_SP);
        at.addView(number,new FrameLayout.LayoutParams(-1,-1));
    }
    void centeredFolderGlyph(FrameLayout at,TextView title,int maxSize){
        View icon=new View(host){
            final PixelGlyph pixels=new PixelGlyph(Glyph.FOLDER,maxSize,true);
            {pixels.recolor(alpha(appearance.accentOnDark(),0x76));}
            @Override protected void onDraw(Canvas canvas){
                float w=getWidth(),h=getHeight(),cx=w/2f,cy=h/2f;
                float above=title.getBottom()+dp(3),side=Math.min(dp(maxSize),Math.min(w,h));
                // The visible folder ink spans roughly 70% of its pixel square. Center on the entire tile,
                // using a small fallback only when a large two-line title makes a geometric center impossible.
                float centered=(cy-above)/.35f;
                if(centered<side){if(centered>=dp(40))side=centered;else{side=Math.min(side,Math.min(dp(40),Math.max(0,(h-above)/.70f)));cy=Math.max(cy,above+side*.35f);}}
                if(side<=0)return;pixels.setBounds(Math.round(cx-side/2),Math.round(cy-side/2),Math.round(cx+side/2),Math.round(cy+side/2));pixels.draw(canvas);
            }
        };
        icon.setTag(STYLE_TAG,"folderSymbol");icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);at.addView(icon,0,new FrameLayout.LayoutParams(-1,-1));
    }
    void decorativeGlyph(FrameLayout at,Glyph glyph,int size){
        ImageView icon=new ImageView(host);PixelGlyph pixels=new PixelGlyph(glyph,size);pixels.recolor(alpha(appearance.accentOnDark(),0x76));icon.setImageDrawable(pixels);icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);at.addView(icon,new FrameLayout.LayoutParams(dp(size),dp(size),Gravity.CENTER));
    }
    void actionGlyph(Button button,Glyph glyph){
        PixelGlyph pixels=new PixelGlyph(glyph,20);pixels.setBounds(0,0,dp(20),dp(20));pixels.recolor(appearance.accentOnDark());button.setCompoundDrawablesRelative(pixels,null,null,null);button.setCompoundDrawablePadding(dp(6));button.setGravity(Gravity.CENTER);button.setPadding(dp(9),dp(8),dp(9),dp(8));button.setMinHeight(dp(68));button.setMinimumHeight(dp(68));
    }
    void rainbow(SeekBar bar){rainbow(bar,appearance);}
    void rainbow(SeekBar bar,Appearance palette){
        int[] colors=new int[13];for(int i=0;i<colors.length;i++)
            colors[i]=palette.monochrome()?palette.toneHsl(0,0,.24+i*.04):Appearance.hsl(i*30,.88,.54);
        GradientDrawable line=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,colors);line.setCornerRadius(dp(5));line.setSize(dp(300),dp(8));
        LayerDrawable track=new LayerDrawable(new Drawable[]{line});track.setLayerHeight(0,dp(8));track.setLayerGravity(0,Gravity.CENTER_VERTICAL|Gravity.FILL_HORIZONTAL);
        bar.setProgressTintList(null);bar.setProgressBackgroundTintList(null);bar.setProgressDrawable(track);
    }
    void brightnessTrack(SeekBar bar,Appearance palette){
        GradientDrawable line=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{palette.color(0xff111416),new Appearance(90,palette.hue(),100,palette.monochrome()).accent()});line.setCornerRadius(dp(5));line.setSize(dp(300),dp(8));
        LayerDrawable track=new LayerDrawable(new Drawable[]{line});track.setLayerHeight(0,dp(8));track.setLayerGravity(0,Gravity.CENTER_VERTICAL|Gravity.FILL_HORIZONTAL);bar.setProgressTintList(null);bar.setProgressBackgroundTintList(null);bar.setProgressDrawable(track);
    }
    LinearLayout paletteSwatches(LinearLayout at){
        text(at,host.tr("Родственные оттенки"),13,MUTED);
        LinearLayout row=new LinearLayout(host);row.setGravity(Gravity.CENTER_VERTICAL);at.addView(row,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<5;i++){
            View chip=new View(host);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(34),1);lp.leftMargin=dp(3);lp.rightMargin=dp(3);row.addView(chip,lp);
        }
        updatePalette(row,appearance);return row;
    }
    void updatePalette(LinearLayout row,Appearance palette){
        int[] colors={palette.glassBottom(),palette.glassSide(-1),palette.glassSide(1),palette.accent(),palette.accentOnDark()};
        if(row.getParent() instanceof LinearLayout panel && panel.indexOfChild(row)>0 &&
                panel.getChildAt(panel.indexOfChild(row)-1) instanceof TextView caption)
            caption.setText(host.tr(palette.monochrome()?"Градации серого":"Родственные оттенки"));
        String[] names={host.tr("Фон"),host.tr(palette.monochrome()?"Серый фон 1":"Родственный оттенок −20°"),host.tr(palette.monochrome()?"Серый фон 2":"Родственный оттенок +20°"),host.tr("Акцент"),host.tr("Светлый акцент")};
        for(int i=0;i<colors.length;i++){View chip=row.getChildAt(i);chip.setBackground(shape(colors[i],0x66ffffff,CONTROL_RADIUS));chip.setContentDescription(names[i]+" "+String.format(java.util.Locale.ROOT,"#%06X",colors[i]&0xffffff));}
    }
    Button equalButton(LinearLayout at,String label,Runnable task,boolean primary) {
        Button b=button(at,label,task,primary);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)b.getLayoutParams();
        lp.width=0; lp.weight=1; lp.height=-1; b.setLayoutParams(lp); return b;
    }
    void edit(EditText v) {
        v.setTextColor(TEXT); v.setHintTextColor(color(MUTED)); resizeText(v,BODY_TEXT); v.setTag(STYLE_TAG,"edit");
        v.setHighlightColor(alpha(appearance.accentOnDark(),0x66)); v.setMinHeight(dp(CONTROL_HEIGHT));
        v.setPadding(dp(13),dp(10),dp(13),dp(10));
        paintEdit(v);
    }
    void composer(EditText v){edit(v);v.setTag(STYLE_TAG,"composerEdit");paintComposer(v);}
    private void paintComposer(EditText v){
        paintInputColors(v);StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},new FrostedSurface(appearance,CONTROL_RADIUS,true,false,SURFACE_COMPOSER,appearance.accentOnDark()));
        background.addState(new int[]{},new FrostedSurface(appearance,CONTROL_RADIUS,true,false,SURFACE_COMPOSER,alpha(appearance.glassEdge(false),0x70)));v.setBackground(background);
    }
    private void paintEdit(EditText v) {
        paintInputColors(v);
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},fieldGlass(appearance,CONTROL_RADIUS,appearance.accentOnDark()));
        background.addState(new int[]{},fieldGlass(appearance,CONTROL_RADIUS,alpha(appearance.glassEdge(false),0x70)));
        v.setBackground(background);
    }
    private void paintInputColors(EditText input){
        int tint=appearance.accentOnDark();input.setHintTextColor(color(MUTED));input.setHighlightColor(alpha(tint,0x66));
        Drawable cursor=input.getTextCursorDrawable();if(cursor!=null){cursor=cursor.mutate();cursor.setTint(tint);input.setTextCursorDrawable(cursor);}
        Drawable left=input.getTextSelectHandleLeft();if(left!=null){left=left.mutate();left.setTint(tint);input.setTextSelectHandleLeft(left);}
        Drawable right=input.getTextSelectHandleRight();if(right!=null){right=right.mutate();right.setTint(tint);input.setTextSelectHandleRight(right);}
        Drawable insert=input.getTextSelectHandle();if(insert!=null){insert=insert.mutate();insert.setTint(tint);input.setTextSelectHandle(insert);}
    }
    private ColorStateList controlTint(Appearance palette){
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{android.R.attr.state_checked},{}},new int[]{0xff777777,palette.accentOnDark(),0xffb0b0b0});
    }
    void switchPalette(Switch toggle,Appearance palette){
        toggle.setThumbTintList(controlTint(palette));
        toggle.setTrackTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{android.R.attr.state_checked},{}},new int[]{0xff333333,Appearance.mix(0xff343434,palette.accent(),50),0xff454545}));
    }
    private void paintSpinner(Spinner s){
        s.setBackground(fieldGlass(appearance,CONTROL_RADIUS,LINE));s.setPopupBackgroundDrawable(new FrostedSurface(appearance,CONTROL_RADIUS,false,false,SURFACE_DIALOG,0));
        s.setPadding(dp(9),dp(4),dp(9),dp(4));
    }
    void spinner(Spinner s) {
        paintSpinner(s);s.setMinimumHeight(dp(CONTROL_HEIGHT));
    }
    Drawable dialogSurface() { return new FrostedSurface(appearance,CARD_RADIUS,false,false,SURFACE_DIALOG,0); }
    Drawable characterChooserSurface(){
        return new Drawable(){
            final GlassBackdrop backdrop=new GlassBackdrop();
            final Paint border=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas canvas){
                Rect r=getBounds();if(r.isEmpty())return;
                RectF rect=new RectF(r);Path clip=new Path();clip.addRoundRect(rect,dp(CARD_RADIUS),dp(CARD_RADIUS),Path.Direction.CW);
                int save=canvas.save();canvas.clipPath(clip);backdrop.setBounds(r);backdrop.draw(canvas);drawGrain(canvas,rect,border,165);canvas.restoreToCount(save);
                border.setStyle(Paint.Style.STROKE);border.setStrokeWidth(dp(1));border.setColor(alpha(appearance.glassEdge(false),0xa0));rect.inset(.5f,.5f);canvas.drawRoundRect(rect,dp(CARD_RADIUS),dp(CARD_RADIUS),border);
            }
            @Override public void setAlpha(int a){}
            @Override public void setColorFilter(ColorFilter f){}
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }
    LinearLayout bubble(LinearLayout at, boolean prose) {
        LinearLayout l=new LinearLayout(host);
        l.setOrientation(prose?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setTag(STYLE_TAG,prose?"glassInset":"glassBubble");l.setBackground(glass(appearance,prose?CARD_RADIUS:CONTROL_RADIUS,prose,false));
        l.setPadding(dp(prose?16:10),dp(prose?8:3),dp(prose?16:4),dp(prose?8:3));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(prose?3:5); at.addView(l,lp);
        return l;
    }
    void avatar(LinearLayout at, Story.Person p, int side) {
        FrameLayout tile=new FrameLayout(host);
        fillAvatar(tile,p,20);
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(side),dp(side));
        if(at.getOrientation()==LinearLayout.HORIZONTAL) lp.rightMargin=dp(8); else lp.bottomMargin=dp(5);
        at.addView(tile,lp);
    }
    void fillAvatar(FrameLayout tile, Story.Person p, int letterSize) {
        tile.removeAllViews();
        tile.setBackground(fieldGlass(appearance,CONTROL_RADIUS,LINE)); tile.setClipToOutline(true);
        TextView initial=new TextView(host);
        initial.setText(p.name().isBlank()?"?":new String(Character.toChars(p.name().codePointAt(0))));
        accentText(initial); initial.setGravity(Gravity.CENTER); resizeText(initial,letterSize);
        tile.addView(initial,new FrameLayout.LayoutParams(-1,-1));
        if(!p.avatar().isEmpty()) {
            ImageView image=new ImageView(host); image.setScaleType(ImageView.ScaleType.FIT_XY);
            image.setImageDrawable(Avatar.drawable(p.avatar()));
            tile.addView(image,new FrameLayout.LayoutParams(-1,-1));
        }
    }
    enum Glyph {
        NOTE(new String[]{
                "..########..",
                "..#......#..",
                "..#.####.#..",
                "..#......#..",
                "..#.####.#..",
                "..#......#..",
                "..#.###..#..",
                "..#......#..",
                "..#....###..",
                "..#....##...",
                "..######....",
                "............"}),
        STORY_SETTINGS(new String[]{
                ".....##.....",
                "..#..##..#..",
                ".###.##.###.",
                "..########..",
                "...##..##...",
                "####....####",
                "####....####",
                "...##..##...",
                "..########..",
                ".###.##.###.",
                "..#..##..#..",
                ".....##....."}),
        INSERT(new String[]{
                ".#######....",
                ".#.....#....",
                ".#.#######..",
                ".#.#.....#..",
                ".#.#.....#..",
                ".#.#.....#..",
                ".#.#.....#..",
                ".###.....#..",
                "...#.....#..",
                "...#######..",
                "............",
                "............"}),
        REGENERATE(new String[]{
                "............",
                "....####..#.",
                "...##..##.#.",
                "..##...####.",
                ".##.........",
                ".##.........",
                ".........##.",
                ".........##.",
                ".####...##..",
                ".#.##..##...",
                ".#..####....",
                "............"}),
        // Original branch bitmap rotated by 180 degrees at the glyph level.
        BRANCH(new String[]{
                "........##..",
                "........##..",
                ".........#..",
                "......####..",
                "....###..#..",
                "...##....#..",
                "..##.....#..",
                "..#......#..",
                "..#......#..",
                "..##....##..",
                "..##....##..",
                "............"}),
        PENCIL(new String[]{".........##.","........####",".......####.","......####..",".....####...","....####....","...####.....","..####......",".####.......",".###........",".##.........","............"}),
        SEND(new String[]{
                "............",
                ".##.........",
                ".####.......",
                "..#####.....",
                "..#######...",
                "...########.",
                "...########.",
                "..#######...",
                "..#####.....",
                ".####.......",
                ".##.........",
                "............"}),
        DOC(new String[]{"............","..######....","..#....##...","..#....###..","..#......#..","..#.####.#..","..#......#..","..#.####.#..","..#......#..","..########..","............","............"}),
        DOWNLOAD(new String[]{"............",".....##.....",".....##.....",".....##.....","...######...","....####....",".....##.....",".#........#.",".#........#.",".##########.","............","............"}),
        TRASH(new String[]{"............","....####....","..########..","..########..","...#....#...","...#.#..#...","...#.#..#...","...#.#..#...","...#....#...","...######...","............","............"}),
        PALETTE(new String[]{"............","...######...","..########..",".##.##.####.",".##.####.##.",".##########.",".#..#######.",".##.#####...","..######....","...####.....","............","............"}),
        BACK(new String[]{"............","............","....##......","...##.......","..##........",".##########.",".##########.","..##........","...##.......","....##......","............","............"}),
        SCROLL_UP(new String[]{"............",".....##.....","....####....","...######...","..##.##.##..",".##..##..##.",".....##.....",".....##.....",".....##.....",".....##.....","............","............"}),
        SCROLL_DOWN(new String[]{"............","............",".....##.....",".....##.....",".....##.....",".....##.....",".##..##..##.","..##.##.##..","...######...","....####....",".....##.....","............"}),
        PLUS(new String[]{"............","............",".....##.....",".....##.....",".....##.....","..########..","..########..",".....##.....",".....##.....",".....##.....","............","............"}),
        WORLD(new String[]{"............","...######...","..##....##..",".##..##..##.",".#...##...#.",".##########.",".##########.",".#...##...#.",".##..##..##.","..##....##..","...######...","............"}),
        FOLDER(new String[]{"............","............",".####.......",".#####......",".##########.",".#........#.",".#........#.",".#........#.",".#........#.",".##########.","............","............"}),
        BOOK(new String[]{
                "............",
                "............",
                ".####..####.",
                ".#...##...#.",
                ".#...##...#.",
                ".#.#.##.#.#.",
                ".#...##...#.",
                ".#.#.##.#.#.",
                ".#...##...#.",
                ".####..####.",
                ".....##.....",
                "............"}),
        PROFILE(new String[]{
                "............",
                "....####....",
                "...######...",
                "...######...",
                "...######...",
                "....####....",
                "............",
                "...######...",
                "..########..",
                ".##########.",
                ".##########.",
                "............"}),
        COG(new String[]{
                "....####....",
                "....####....",
                "..#.####.#..",
                ".##########.",
                ".###....###.",
                "####....####",
                "####....####",
                ".###....###.",
                ".##########.",
                "..#.####.#..",
                "....####....",
                "....####...."}),
        HELP(new String[]{
                "............",
                "...######...",
                "..########..",
                "..##....##..",
                "........##..",
                ".......##...",
                ".....###....",
                ".....##.....",
                "............",
                ".....##.....",
                ".....##.....",
                "............"}),
        WAND(new String[]{
                ".....#......",
                "............",
                "...#.....#..",
                "........###.",
                "..#...#..#..",
                ".....###....",
                "....###.....",
                "...##...#...",
                "..##........",
                ".##.........",
                ".#..........",
                "............"});
        final String[] cells;
        Glyph(String[] cells){this.cells=cells;}
    }
    ImageButton icon(LinearLayout at,Glyph glyph,String description,Runnable click) {
        return icon(at,glyph,description,24,48,48,click);
    }
    ImageButton icon(LinearLayout at,Glyph glyph,String description,int size,int width,int height,Runnable click) {
        ImageButton b=new ImageButton(host);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(alpha(appearance.accentOnDark(),0x29)),
                null,shape(0xffffffff,0,CONTROL_RADIUS)));
        b.setPadding(0,0,0,0);
        b.setImageDrawable(new PixelGlyph(glyph,size));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setContentDescription(description); b.setTooltipText(description);
        b.setOnClickListener(v->click.run()); b.setFocusable(true);
        at.addView(b,new LinearLayout.LayoutParams(dp(width),dp(height)));
        return b;
    }
    void scrollGlyph(ImageButton button,boolean toStart,String description) {
        Glyph glyph=toStart?Glyph.SCROLL_UP:Glyph.SCROLL_DOWN;
        if(!(button.getDrawable() instanceof PixelGlyph p)||p.glyph!=glyph)
            button.setImageDrawable(new PixelGlyph(glyph,22));
        if(!description.contentEquals(button.getContentDescription()==null?"":button.getContentDescription())){
            button.setContentDescription(description);button.setTooltipText(description);
        }
    }
    FrameLayout navTray() {
        FrameLayout tray=new FrameLayout(host);
        tray.setTag(STYLE_TAG,"glassNav");tray.setBackground(new FrostedSurface(appearance,NAV_RADIUS,false,false,SURFACE_CHROME,0));
        return tray;
    }
    void navSlider(View slider) {
        slider.setTag(STYLE_TAG,"navSlider");
        slider.setBackground(primaryBackground(CONTROL_RADIUS));
        slider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void navGlyph(ImageButton button,boolean active) {
        button.setTag(STYLE_TAG,active?"navOn":"navOff");
        if(button.getDrawable() instanceof PixelGlyph p) p.recolor(active?appearance.onAccent():TEXT);
    }
    private final class PixelGlyph extends Drawable {
        final Glyph glyph;
        final Paint paint=new Paint();
        final int side;final boolean optical;
        PixelGlyph(Glyph glyph,int size){this(glyph,size,false);}
        PixelGlyph(Glyph glyph,int size,boolean optical) {
            this.glyph=glyph;
            this.side=size;this.optical=optical;
            paint.setColor(glyph==Glyph.INSERT?TEXT:appearance.accentOnDark());
        }
        void recolor(int color) { paint.setColor(color); invalidateSelf(); }
        @Override public int getIntrinsicWidth() { return dp(side); }
        @Override public int getIntrinsicHeight() { return dp(side); }
        @Override public void draw(Canvas canvas) {
            Rect r=getBounds();
            float side=Math.min(r.width(),r.height()), unit=side/12f;
            float x=r.exactCenterX()-side/2f, y=r.exactCenterY()-side/2f;
            if(optical){
                float sx=0,sy=0;int count=0;for(int j=0;j<glyph.cells.length;j++)for(int i=0;i<glyph.cells[j].length();i++)if(glyph.cells[j].charAt(i)=='#'){sx+=i+.5f;sy+=j+.5f;count++;}
                if(count>0){x+=(6-sx/count)*unit;y+=(6-sy/count)*unit;}
            }
            for(int j=0;j<glyph.cells.length;j++) for(int i=0;i<glyph.cells[j].length();i++)
                if(glyph.cells[j].charAt(glyph==Glyph.WAND?11-i:i)=='#')
                    canvas.drawRect(Math.round(x+i*unit),Math.round(y+j*unit),
                            Math.round(x+(i+1)*unit),Math.round(y+(j+1)*unit),paint);
        }
        @Override public void setAlpha(int a) { paint.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    FrameLayout novelTile(LinearLayout row) {
        FrameLayout tile=new FrameLayout(host) {
            @Override protected void onMeasure(int width,int height) {
                int w=MeasureSpec.getSize(width);
                super.onMeasure(width,MeasureSpec.makeMeasureSpec(Math.round(w*4f/3),MeasureSpec.EXACTLY));
            }
        };
        tile.setTag(STYLE_TAG,"glassCard");tile.setBackground(glass(appearance,CARD_RADIUS,false,false));
        tile.setPadding(dp(TILE_PADDING),dp(TILE_PADDING),dp(TILE_PADDING),dp(TILE_PADDING));
        row.addView(tile,new LinearLayout.LayoutParams(0,-2,1));
        return tile;
    }
    /** Primary creation action is its own row, with the same gap as the tile stack. */
    Button settingLibraryButton(LinearLayout at,String label,Runnable task){
        Button button=button(at,label,task,true);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)button.getLayoutParams();lp.bottomMargin=dp(GAP);button.setLayoutParams(lp);
        return button;
    }
    SettingTile settingTile(LinearLayout at){
        SettingTile tile=new SettingTile();tile.setTag(STYLE_TAG,"glassCard");tile.setBackground(glass(appearance,CARD_RADIUS,false,false));tile.setPadding(dp(TILE_PADDING),dp(TILE_PADDING),dp(TILE_PADDING),dp(TILE_PADDING));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(GAP);at.addView(tile,lp);return tile;
    }
    /** Full-width setting tiles use their content height, with a 4:3 ceiling. */
    final class SettingTile extends LinearLayout {
        private TextView title,epoch,description;private View controls;
        private int lastWidth=-1,lastCap=-1;
        SettingTile(){super(ReplayUi.this.host);setOrientation(VERTICAL);}
        void parts(TextView title,TextView epoch,TextView description,View controls){
            this.title=title;this.epoch=epoch;this.description=description;this.controls=controls;
        }
        private int heightOf(View child,int width){
            if(child==null||child.getVisibility()==GONE)return 0;
            measureChildWithMargins(child,width,0,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED),0);
            MarginLayoutParams lp=(MarginLayoutParams)child.getLayoutParams();return child.getMeasuredHeight()+lp.topMargin+lp.bottomMargin;
        }
        @Override protected void onMeasure(int width,int height){
            int w=MeasureSpec.getSize(width),cap=Math.round(w*3f/4);
            if(MeasureSpec.getMode(height)!=MeasureSpec.UNSPECIFIED)cap=Math.min(cap,MeasureSpec.getSize(height));
            if(title==null||w<=0){super.onMeasure(width,MeasureSpec.makeMeasureSpec(Math.max(0,cap),MeasureSpec.AT_MOST));return;}
            if(w!=lastWidth||cap!=lastCap){if(title.getMaxLines()!=2)title.setMaxLines(2);epoch.setVisibility(epoch.length()==0?GONE:VISIBLE);lastWidth=w;lastCap=cap;}
            int padding=getPaddingTop()+getPaddingBottom();
            int fixed=padding+heightOf(title,width)+heightOf(epoch,width)+heightOf(controls,width);
            boolean hasDescription=description.length()>0;
            int oneLine=description.getLineHeight()+description.getPaddingTop()+description.getPaddingBottom()+dp(3);
            // Reserve the action row before limiting the prose. At narrow widths the title may use one line.
            if(fixed+(hasDescription?oneLine:0)>cap&&title.getMaxLines()>1){title.setMaxLines(1);fixed=padding+heightOf(title,width)+heightOf(epoch,width)+heightOf(controls,width);}
            if(fixed>cap&&epoch.getVisibility()!=GONE){epoch.setVisibility(GONE);fixed=padding+heightOf(title,width)+heightOf(controls,width);}
            int remaining=Math.max(0,cap-fixed);
            if(!hasDescription||remaining<oneLine-dp(3)){description.setVisibility(GONE);}
            else{
                description.setVisibility(VISIBLE);
                int maxLines=Math.max(1,(remaining-description.getPaddingTop()-description.getPaddingBottom())/Math.max(1,description.getLineHeight()));
                if(description.getMaxLines()!=maxLines)description.setMaxLines(maxLines);
                while(heightOf(description,width)>remaining&&maxLines>1){description.setMaxLines(--maxLines);}
                if(heightOf(description,width)>remaining)description.setVisibility(GONE);
            }
            super.onMeasure(width,MeasureSpec.makeMeasureSpec(Math.max(0,cap),MeasureSpec.AT_MOST));
        }
    }
    void typing(LinearLayout at) {
        View dots=new View(host) {
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            android.animation.ValueAnimator timing;
            float phase;
            @Override public void onVisibilityAggregated(boolean visible) {
                super.onVisibilityAggregated(visible);
                if (!visible) { stop(); return; }
                if(timing!=null || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
                timing=android.animation.ValueAnimator.ofFloat(0f,1f);
                timing.setDuration(1260); timing.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                timing.setInterpolator(new android.view.animation.LinearInterpolator());
                timing.addUpdateListener(a->{phase=(float)a.getAnimatedValue(); invalidate();});
                timing.start();
            }
            private void stop() { if(timing!=null) { timing.cancel(); timing=null; } }
            @Override protected void onDetachedFromWindow() {
                stop(); super.onDetachedFromWindow();
            }
            @Override protected void onDraw(Canvas c) {
                for(int n=0;n<3;n++) {
                    double wave=.5+.5*Math.cos((phase-n*.16)*Math.PI*2);
                    paint.setColor(appearance.accentOnDark()); paint.setAlpha((int)(86+150*wave));
                    int x=dp(2+11*n), y=(int)(getHeight()*.5f-wave*dp(2))-dp(3);
                    c.drawRect(x,y,x+dp(6),y+dp(6),paint);
                }
            }
        };
        dots.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        at.addView(dots,new LinearLayout.LayoutParams(dp(39),dp(33)));
        TextView state=text(at,host.tr("Пишется следующий пост"),13,MUTED);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        state.setPadding(dp(6),0,0,0);
    }
    Drawable deck() { return glass(appearance,CARD_RADIUS,false,true); }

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
            p.setColor(color(LINE)); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1));
            box.inset(.5f,.5f); c.drawRoundRect(box,dp(CARD_RADIUS),dp(CARD_RADIUS),p); p.setStyle(Paint.Style.FILL);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
