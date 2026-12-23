package io.github.kiwedmix.replay;

import java.util.*;

/** Small presentation-only markup parser. Indices are UTF-16 offsets for Android spans. */
final class StoryMarkup {
    enum Kind { BOLD, ITALIC, STRIKE, CODE, HEADING, QUOTE }
    record Span(int start,int end,Kind kind) {}
    record Styled(String text,List<Span> spans) {}
    private record Marker(String text,Kind kind,Kind extra) {}
    private static final List<Marker> MARKERS=List.of(
            new Marker("***",Kind.BOLD,Kind.ITALIC),new Marker("___",Kind.BOLD,Kind.ITALIC),
            new Marker("**",Kind.BOLD,null),new Marker("__",Kind.BOLD,null),
            new Marker("~~",Kind.STRIKE,null),new Marker("\u0060",Kind.CODE,null),
            new Marker("*",Kind.ITALIC,null),new Marker("_",Kind.ITALIC,null));

    static Styled parse(String raw) {
        StringBuilder text=new StringBuilder(raw.length());
        List<Span> spans=new ArrayList<>();
        String[] lines=raw.split("\n",-1);
        for(int i=0;i<lines.length;i++) {
            if(i!=0) text.append('\n');
            String line=lines[i];
            int start=0, head=0;
            Kind block=null;
            while(head<line.length()&&head<6&&line.charAt(head)=='#') head++;
            if(head>0&&head+1<line.length()&&line.charAt(head)==' ') {
                start=head+1; block=Kind.HEADING;
            } else if(line.startsWith("> ")&&line.length()>2) {
                start=2; block=Kind.QUOTE;
            }
            int output=text.length();
            inline(line,start,line.length(),text,spans,0);
            add(spans,output,text.length(),block);
        }
        return new Styled(text.toString(),List.copyOf(spans));
    }
    private static void add(List<Span> spans,int start,int end,Kind kind) {
        if(kind!=null&&end>start) spans.add(new Span(start,end,kind));
    }
    private static boolean insideWord(String s,int left,int right,int end) {
        return left>0&&right<end&&Character.isLetterOrDigit(s.charAt(left-1))&&Character.isLetterOrDigit(s.charAt(right));
    }
    private static int close(String s,int from,int end,Marker m) {
        String token=m.text();
        char mark=token.charAt(0);
        int n=token.length();
        for(int i=from;i+n<=end;i++){
            if(s.charAt(i)=='\\') {
                if(m.kind()!=Kind.CODE) i++;
                continue;
            }
            if(!s.startsWith(token,i)||i==from) continue;
            int stop=i+n;
            if(mark=='*'||mark=='_') while(stop<end&&s.charAt(stop)==mark) stop++;
            if((m.kind()==Kind.CODE||!Character.isWhitespace(s.charAt(i-1)))
                    &&(mark!='_'||!insideWord(s,i,stop,end))) return stop-n;
            i=stop-1;
        }
        return -1;
    }
    private static void inline(String s,int from,int end,StringBuilder text,List<Span> spans,int depth) {
        if(depth>12) { text.append(s,from,end); return; }
        for(int i=from;i<end;) {
            char ch=s.charAt(i);
            if(ch=='\\'&&i+1<end&&"\\*_~#>\u0060".indexOf(s.charAt(i+1))>=0) {
                text.append(s.charAt(i+1)); i+=2; continue;
            }
            boolean found=false;
            for(Marker m:MARKERS) {
                int after=i+m.text().length();
                if(after>=end||!s.startsWith(m.text(),i)
                        ||(m.kind()!=Kind.CODE&&Character.isWhitespace(s.charAt(after)))
                        ||(ch=='_'&&insideWord(s,i,after,end))) continue;
                int closing=close(s,after,end,m);
                if(closing<=after) continue;
                int start=text.length();
                if(m.kind()==Kind.CODE) text.append(s,after,closing);
                else inline(s,after,closing,text,spans,depth+1);
                add(spans,start,text.length(),m.kind());
                add(spans,start,text.length(),m.extra());
                i=closing+m.text().length();
                found=true;
                break;
            }
            if(!found) { text.append(ch); i++; }
        }
    }
}
