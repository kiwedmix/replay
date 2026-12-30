package io.github.kiwedmix.replay;

/** Local display preferences. All text multipliers are relative to the original design in sp. */
record Appearance(int size, int hue, int brightness, boolean monochrome) {
    static final int MIN_SIZE=60, MAX_SIZE=100;
    static final int DEFAULT_SIZE=90, DEFAULT_HUE=189, DEFAULT_BRIGHTNESS=91;
    static final int CYAN=0xff0cc8e8, INK=0xff1f1f1f, WHITE=0xfff5f5f5;
    static final Appearance DEFAULT=new Appearance(DEFAULT_SIZE,DEFAULT_HUE,DEFAULT_BRIGHTNESS);

    // Legacy callers and persisted settings default to the original colored palette.
    Appearance(int size,int hue,int brightness){this(size,hue,brightness,false);}
    Appearance {
        size=clamp(size,MIN_SIZE,MAX_SIZE);
        hue=clamp(hue,0,359);
        brightness=clamp(brightness,10,100);
    }
    static int migrateSize(int previous) { return switch(previous) { case 0 -> 80; case 1 -> 90; case 2 -> 100; default -> previous; }; }
    private static int clamp(int x,int a,int b) { return Math.min(b,Math.max(a,x)); }
    float scale() { return size/100f; }
    int accent() {
        if(monochrome){int gray=(int)Math.round(brightness*255.0/100.0);return 0xff000000|(gray<<16)|(gray<<8)|gray;}
        if(hue==DEFAULT_HUE && brightness==DEFAULT_BRIGHTNESS) return CYAN;
        double v=brightness/100.0, c=v*.95, x=c*(1-Math.abs(hue/60.0%2-1)), m=v-c;
        double[] rgb=switch(hue/60) {
            case 0 -> new double[]{c,x,0}; case 1 -> new double[]{x,c,0}; case 2 -> new double[]{0,c,x};
            case 3 -> new double[]{0,x,c}; case 4 -> new double[]{x,0,c}; default -> new double[]{c,0,x};
        };
        return 0xff000000 | ((int)Math.round((rgb[0]+m)*255)<<16) |
                ((int)Math.round((rgb[1]+m)*255)<<8) | (int)Math.round((rgb[2]+m)*255);
    }
    int onAccent() {
        int base=accent();
        if(contrast(INK,base)>=4.5) return INK;
        return contrast(0xff000000,base) >= contrast(0xffffffff,base) ? 0xff000000 : 0xffffffff;
    }
    int accentOnDark() {
        int color=accent();
        // Keep text readable even if the user picks a very dark accent fill.
        for(int p=0;contrast(color,glassContrastCeiling())<4.5 && p<100;p+=2) color=mix(accent(),WHITE,p+2);
        return color;
    }
    // The glass palette uses bounded luminance rather than unrestricted bright gradients.
    static int glassContrastCeiling(){return 0xff484848;}
    static int hsl(double hue,double saturation,double lightness){
        hue=((hue%360)+360)%360;double c=(1-Math.abs(2*lightness-1))*saturation,x=c*(1-Math.abs(hue/60%2-1)),m=lightness-c/2;
        double[] rgb=switch((int)(hue/60)){case 0->new double[]{c,x,0};case 1->new double[]{x,c,0};case 2->new double[]{0,c,x};case 3->new double[]{0,x,c};case 4->new double[]{x,0,c};default->new double[]{c,0,x};};
        return 0xff000000|((int)Math.round((rgb[0]+m)*255)<<16)|((int)Math.round((rgb[1]+m)*255)<<8)|(int)Math.round((rgb[2]+m)*255);
    }
    /** Neutralize non-palette chrome tokens without touching photographs or stored hues. */
    int color(int argb){
        if(!monochrome)return argb;
        int gray=(int)Math.round(.2126*((argb>>>16)&255)+.7152*((argb>>>8)&255)+.0722*(argb&255));
        return (argb&0xff000000)|(gray<<16)|(gray<<8)|gray;
    }
    int toneHsl(double hue,double saturation,double lightness){return hsl(hue,monochrome?0:saturation,lightness);}
    private int boundedGlass(int color){
        int safe=color;
        // White and muted text stay legible on every accent hue, including yellow.
        for(int p=0;luminance(safe)>luminance(glassContrastCeiling())&&p<100;p+=2) safe=mix(color,glassTop(),p+2);
        return safe;
    }
    int upperShade(){return toneHsl(hue+82,.72,.050);}
    int glassTop(){return color(0xff050708);}
    int glassMid(){return toneHsl(hue-20,.52,.07);}
    int glassBottom(){return toneHsl(hue,.47,.09);}
    int glassGlow(){return boundedGlass(toneHsl(hue,.78,.34*(.90+.10*brightness/100.0)));}
    int glassSide(int sign){return boundedGlass(toneHsl(hue+sign*20,.72,.30*(.90+.10*brightness/100.0)));}
    int glassCorner(int sign){return boundedGlass(toneHsl(hue+sign*20,.80,.47*(.90+.10*brightness/100.0)));}
    int glassCard(boolean lower,boolean fresh){
        return boundedGlass(mix(glassBottom(),toneHsl(hue+(lower?-20:0),lower?.27:.38,lower?.37:.62),fresh?21:lower?9:12));
    }
    int primaryStop(int offset){
        // Keep a subtle tonal gradient in monochrome; the saved hue is still untouched.
        int candidate=new Appearance(size,Math.floorMod(hue+offset,360),monochrome?brightness+offset/2:brightness,monochrome).accent();
        int fill=accent(),fg=onAccent();int c=candidate;
        for(int p=0;!readableGradient(c,fill,fg)&&p<100;p+=2)c=mix(candidate,fill,p+2);
        return c;
    }
    private static boolean readableGradient(int a,int b,int fg){for(int i=0;i<=100;i+=5)if(contrast(mix(a,b,i),fg)<4.5)return false;return true;}
    int glassEdge(boolean fresh){return mix(color(0xff506068),toneHsl(hue,.38,.72),fresh?41:16);}
    static int mix(int a,int b,int percent) {
        int out=0xff000000;
        for(int n:new int[]{0,8,16}) out|=((((a>>>n)&255)*(100-percent)+((b>>>n)&255)*percent+50)/100)<<n;
        return out;
    }
    static double contrast(int a,int b) {
        double aa=luminance(a), bb=luminance(b);
        return (Math.max(aa,bb)+.05)/(Math.min(aa,bb)+.05);
    }
    private static double luminance(int color) {
        return .2126*linear((color>>>16)&255)+.7152*linear((color>>>8)&255)+.0722*linear(color&255);
    }
    private static double linear(int value) {
        double s=value/255.0;
        return s<=.04045?s/12.92:Math.pow((s+.055)/1.055,2.4);
    }
}
