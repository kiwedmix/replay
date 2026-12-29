package io.github.kiwedmix.replay;

import java.io.IOException;

/**
 * Non-recursive preflight before parsing data received from a provider or opened document.
 * Android's JSONTokener is permissive and recursive; size alone does not cap its stack depth.
 * This only verifies structural depth/string boundaries. JSONObject still validates the data model.
 */
final class JsonGuard {
    static final int MAX_DEPTH=64;
    private JsonGuard(){}

    /** Return unchanged input if it is a bounded, single JSON object with valid string boundaries. */
    static String object(String input,int maxChars)throws IOException{
        if(input==null||maxChars<1||input.length()>maxChars)throw invalid();
        // Android's JSONTokener accepts a UTF-8 BOM decoded at the beginning.
        if(input.startsWith("\uFEFF"))input=input.substring(1);
        char[] stack=new char[MAX_DEPTH];
        int depth=0,literalLength=0;boolean inString=false,started=false,closed=false;
        for(int i=0;i<input.length();i++){
            char ch=input.charAt(i);
            if(inString){
                if(ch=='"'){inString=false;continue;}
                if(ch<0x20)throw invalid();
                if(ch!='\\')continue;
                if(++i>=input.length())throw invalid();
                char escape=input.charAt(i);
                if(escape=='u'){
                    if(i+4>=input.length())throw invalid();
                    for(int j=0;j<4;j++)if(!hex(input.charAt(++i)))throw invalid();
                }else if("\"\\/bfnrt".indexOf(escape)<0)throw invalid();
                continue;
            }
            if(ch==' '||ch=='\r'||ch=='\n'||ch=='\t'){literalLength=0;continue;}
            if(closed)throw invalid();
            if(!started){if(ch!='{')throw invalid();started=true;}
            switch(ch){
                case '{','[' -> {
                    if(depth==MAX_DEPTH)throw invalid();
                    stack[depth++]=ch;literalLength=0;
                }
                case '}',']' -> {
                    if(depth==0||(ch=='}'?stack[depth-1]!='{':stack[depth-1]!='['))throw invalid();
                    if(--depth==0)closed=true;literalLength=0;
                }
                case '"' -> {if(depth==0)throw invalid();inString=true;literalLength=0;}
                case ':',',' -> {if(depth==0)throw invalid();literalLength=0;}
                // Reject lenient single-quoted strings, comments and other extensions so they
                // cannot hide structural delimiters from this strict scanner.
                default -> {
                    if(depth==0||!(ch=='-'||ch=='+'||ch=='.'
                            ||(ch>='0'&&ch<='9')||"truefalsnE".indexOf(ch)>=0))throw invalid();
                    // Bound expensive numeric parsing as well as recursive containers.
                    if(++literalLength>1000)throw invalid();
                }
            }
        }
        if(!started||!closed||inString||depth!=0)throw invalid();
        return input;
    }

    private static boolean hex(char c){return c>='0'&&c<='9'||c>='a'&&c<='f'||c>='A'&&c<='F';}
    private static IOException invalid(){return new IOException("Недопустимый формат JSON.");}
}
