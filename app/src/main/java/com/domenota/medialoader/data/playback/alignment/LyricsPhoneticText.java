package com.domenota.medialoader.data.playback.alignment;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only an analysis representation. Never stored in place of the user's lyrics.
 * Russian cardinal readings are hypotheses, not a translation of foreign vocals.
 * Unknown mixed-language tokens remain unsupported rather than being silently dropped. */
public final class LyricsPhoneticText {
    private LyricsPhoneticText(){}
    private static final Pattern TOKENS=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final String[] SMALL={"ноль","один","два","три","четыре","пять","шесть","семь","восемь","девять",
        "десять","одиннадцать","двенадцать","тринадцать","четырнадцать","пятнадцать","шестнадцать",
        "семнадцать","восемнадцать","девятнадцать"};
    private static final String[] TENS={"","","двадцать","тридцать","сорок","пятьдесят","шестьдесят","семьдесят","восемьдесят","девяносто"};
    private static final String[] HUNDREDS={"","сто","двести","триста","четыреста","пятьсот","шестьсот","семьсот","восемьсот","девятьсот"};
    static String number(int n) {
        if(n<20)return SMALL[n];
        if(n<100)return TENS[n/10]+(n%10==0?"":" "+number(n%10));
        if(n<1000)return HUNDREDS[n/100]+(n%100==0?"":" "+number(n%100));
        int k=n/1000;
        String t=k==1?"одна тысяча":k==2?"две тысячи":SMALL[k]+(k<=4?" тысячи":" тысяч");
        return t+(n%1000==0?"":" "+number(n%1000));
    }
    private static String token(String t){
        if(t.equals("2д")||t.equals("2d"))return "два дэ";
        if(t.equals("3д")||t.equals("3d"))return "три дэ";
        if(t.matches("[0-9]{1,4}")){
            if(t.length()>1&&t.charAt(0)=='0'){
                StringBuilder b=new StringBuilder();
                for(int i=0;i<t.length();i++){if(i>0)b.append(' ');b.append(SMALL[t.charAt(i)-'0']);}
                return b.toString();
            }
            return number(Integer.parseInt(t));
        }
        // Keep Cyrillic slang exactly as entered. Explicit accents are presentation, not phonemes.
        String clean=t.replace("\u0301","").replace("\u0300","");
        return clean.matches("[а-яё]+")?clean:null;
    }
    public static String normalize(String line){
        if(line==null||line.length()>4096)return null;
        String text=Normalizer.normalize(line,Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        // Reject decimals, ratios and complex numeric spellings rather than changing their meaning.
        if(Pattern.compile("[0-9][.,:/-][0-9]").matcher(text).find())return null;
        Matcher m=TOKENS.matcher(text);
        StringBuilder out=new StringBuilder();
        int last=0;
        while(m.find()){
            if(!separator(text,last,m.start()))return null;
            String value=token(m.group());
            if(value==null)return null;
            if(out.length()>0)out.append(' ');
            out.append(value);last=m.end();
            if(out.length()>4096)return null;
        }
        if(!separator(text,last,text.length()))return null;
        return out.length()==0?null:out.toString();
    }
    private static boolean separator(String s,int a,int b){
        for(int i=a;i<b;){
            int c=s.codePointAt(i);i+=Character.charCount(c);
            int t=Character.getType(c);
            if(Character.isWhitespace(c)||Character.isSpaceChar(c)||t==Character.DASH_PUNCTUATION||
               t==Character.START_PUNCTUATION||t==Character.END_PUNCTUATION||t==Character.CONNECTOR_PUNCTUATION||
               t==Character.OTHER_PUNCTUATION||t==Character.INITIAL_QUOTE_PUNCTUATION||t==Character.FINAL_QUOTE_PUNCTUATION)continue;
            return false;
        }
        return true;
    }
}
