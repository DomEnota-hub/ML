package com.domenota.medialoader.data.playback.alignment;

import java.text.Normalizer;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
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
    // A small explicit lexicon of Russian readings, not an English recognizer.
    // Unknown Latin words still fail normalization instead of being silently omitted.
    private static final java.util.Map<String,String> LOANWORDS=java.util.Map.ofEntries(
        java.util.Map.entry("flex","флекс"),java.util.Map.entry("crash","краш"),
        java.util.Map.entry("crush","краш"),java.util.Map.entry("rap","рэп"),
        java.util.Map.entry("trap","трэп"),java.util.Map.entry("drill","дрилл"),
        java.util.Map.entry("swag","свэг"),java.util.Map.entry("hype","хайп"),
        java.util.Map.entry("flow","флоу"),java.util.Map.entry("beat","бит"),
        java.util.Map.entry("bass","бас"),java.util.Map.entry("baby","бейби"),
        java.util.Map.entry("boy","бой"),java.util.Map.entry("girl","гёрл"),
        java.util.Map.entry("bro","бро"),java.util.Map.entry("cash","кэш"),
        java.util.Map.entry("money","мани"),java.util.Map.entry("gang","гэнг"),
        java.util.Map.entry("life","лайф"),java.util.Map.entry("like","лайк"),
        java.util.Map.entry("love","лав"),java.util.Map.entry("wow","вау"),
        java.util.Map.entry("ok","окей"),java.util.Map.entry("okay","окей"),
        java.util.Map.entry("vip","вип"),java.util.Map.entry("dj","диджей"),
        java.util.Map.entry("ai","эй ай"),java.util.Map.entry("hd","эйч ди"),
        java.util.Map.entry("tv","ти ви"),java.util.Map.entry("usa","ю эс эй"),
        java.util.Map.entry("usb","ю эс би"),java.util.Map.entry("wi","вай"),
        java.util.Map.entry("fi","фай"),java.util.Map.entry("sorry","сорри"),
        java.util.Map.entry("hello","хеллоу"),java.util.Map.entry("bye","бай")
    );
    private static String token(String t){
        String loan=LOANWORDS.get(t);
        if(loan!=null)return loan;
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
        if(clean.matches("[а-яё]+"))return clean;
        // Correct only accidental visually identical Latin glyphs inside Cyrillic words.
        // A wholly Latin word or any other foreign letter remains unsupported.
        if(!Pattern.compile("[а-яё]").matcher(clean).find())return null;
        String latin="aceopxykmbht",cyr="асеорхукмвнт";
        StringBuilder mixed=new StringBuilder();
        for(int i=0;i<clean.length();i++){
            char ch=clean.charAt(i);int k=latin.indexOf(ch);
            mixed.append(k<0?ch:cyr.charAt(k));
        }
        String fixed=mixed.toString();
        return fixed.matches("[а-яё]+")?fixed:null;
    }
    public static String normalize(String line){
        if(line==null||line.length()>4096)return null;
        String text=Normalizer.normalize(line,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace("\u200b","").replace("\u00ad","").replace("\ufeff","");
        text=text.replaceAll("(?<![\\p{L}\\p{N}])([23])\\s*[-–—]?\\s*[dд](?![\\p{L}\\p{N}])","$1д");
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
    /** Bounded explicit Russian pronunciation alternatives. Do not transliterate arbitrary foreign text. */
    static List<String> alternatives(String line){
        String base=normalize(line);
        if(base==null)return java.util.Collections.emptyList();
        LinkedHashSet<String> variants=new LinkedHashSet<>();
        variants.add(base);
        String other=base.replace("два дэ","ту ди").replace("три дэ","три ди");
        variants.add(other);
        variants.add(base.replace("два дэ","два де").replace("три дэ","три де"));
        return new ArrayList<>(variants);
    }
    static String rejection(String line){
        if(line==null||line.trim().isEmpty())return "EMPTY";
        if(line.length()>4096)return "LENGTH";
        if(Pattern.compile("[0-9][.,:/-][0-9]").matcher(line).find())return "COMPLEX_NUMBER";
        if(Pattern.compile("[a-zA-Z]").matcher(line).find())return "LATIN_OR_MIXED";
        return "UNSUPPORTED_TOKEN_OR_SYMBOL";
    }
    private static boolean separator(String s,int a,int b){
        for(int i=a;i<b;){
            int c=s.codePointAt(i);i+=Character.charCount(c);
            int t=Character.getType(c);
            if(Character.isWhitespace(c)||Character.isSpaceChar(c)||t==Character.DASH_PUNCTUATION||
               t==Character.START_PUNCTUATION||t==Character.END_PUNCTUATION||t==Character.CONNECTOR_PUNCTUATION||
               t==Character.OTHER_PUNCTUATION||t==Character.INITIAL_QUOTE_PUNCTUATION||t==Character.FINAL_QUOTE_PUNCTUATION||c==0x2026)continue;
            return false;
        }
        return true;
    }
}
