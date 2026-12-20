package com.fm.files;

import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** light syntax colouring for the text viewer (comments, strings, numbers, keywords, tags) */
final class Highlighter {
    // colour slots: 0 comment, 1 string, 2 number, 3 keyword, 4 tag / annotation, 5 attribute / key
    private static final int[] DAY = {0xFF7A8082, 0xFF2E7D32, 0xFFD84315, 0xFF6A1B9A, 0xFF1565C0, 0xFF00838F};
    private static final int[] NIGHT = {0xFF8A9499, 0xFF81C784, 0xFFFFAB74, 0xFFCE93D8, 0xFF82B1FF, 0xFF4DD0E1};

    private static final String STR_D = "\"[^\"\\\\\\n]*(?:\\\\.[^\"\\\\\\n]*)*\"";
    private static final String STR_S = "'[^'\\\\\\n]*(?:\\\\.[^'\\\\\\n]*)*'";
    private static final String NUM = "\\b0[xX][0-9a-fA-F]+\\b|\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?[fFlLdD]?\\b";
    private static final String KW = "abstract|as|assert|async|await|boolean|break|byte|case|catch|char|class|const|continue|data|default|defer|do|double"
            + "|else|enum|export|extends|extern|false|final|finally|float|fn|for|fun|func|function|goto|if|implements|import|in|inline|instanceof|int"
            + "|interface|is|let|long|namespace|new|null|object|open|override|package|private|protected|public|return|sealed|short|static|struct"
            + "|super|switch|synchronized|this|throw|throws|trait|true|try|typeof|union|use|val|var|virtual|void|volatile|when|where|while|with|yield"
            + "|nil|None|True|False|self|def|elif|lambda|pass|from|and|or|not|raise|except|del|global|echo|fi|then|done|esac|local|readonly|export";
    private static final String SQLKW = "select|from|where|insert|into|values|update|set|delete|create|table|drop|alter|add|index|view|join|left|right|inner"
            + "|outer|on|as|and|or|not|null|is|in|like|between|order|by|group|having|limit|offset|distinct|union|all|primary|key|foreign|references"
            + "|unique|default|constraint|if|exists|begin|commit|rollback|integer|text|varchar|int|real|blob|boolean|date|datetime";

    private static final Pattern C_LIKE = Pattern.compile("(//[^\\n]*|/\\*[\\s\\S]*?\\*/)|(" + STR_D + "|" + STR_S + ")|(" + NUM + ")|(\\b(?:" + KW + ")\\b)|(@\\w+)");
    private static final Pattern HASH = Pattern.compile("(#[^\\n]*)|(" + STR_D + "|" + STR_S + ")|(" + NUM + ")|(\\b(?:" + KW + ")\\b)");
    private static final Pattern SQL = Pattern.compile("(--[^\\n]*|/\\*[\\s\\S]*?\\*/)|(" + STR_S + ")|(" + NUM + ")|(\\b(?:" + SQLKW + ")\\b)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKUP = Pattern.compile("(<!--[\\s\\S]*?-->)|(</?[A-Za-z][\\w:.\\-]*)|((?<==)(?:\"[^\"\\n]*\"|'[^'\\n]*'))|([\\w:.\\-]+(?==))");
    private static final Pattern JSON = Pattern.compile("(" + STR_D + ")(\\s*:)?|(-?\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b)|\\b(true|false|null)\\b");
    private static final Pattern CSS = Pattern.compile("(/\\*[\\s\\S]*?\\*/)|(" + STR_D + "|" + STR_S + ")|(#[0-9a-fA-F]{3,8}\\b|-?\\b\\d*\\.?\\d+(?:px|em|rem|vh|vw|pt|ms|s|deg)?\\b)|([a-zA-Z-]+)(?=\\s*:)|(@[a-z-]+)");

    private static final List<String> L_C = Arrays.asList("java", "kt", "kts", "js", "mjs", "jsx", "tsx", "c", "cc", "cpp", "h", "hpp", "cs", "go", "rs",
            "php", "swift", "scala", "dart", "groovy", "gradle", "pro", "map");
    private static final List<String> L_HASH = Arrays.asList("py", "sh", "bash", "zsh", "yaml", "yml", "ini", "conf", "cfg", "properties", "toml", "rb",
            "env", "gitignore", "smali", "pl", "r", "mk", "dockerfile", "editorconfig", "ps1", "lock");
    private static final List<String> L_MARK = Arrays.asList("xml", "html", "htm", "xhtml", "plist", "xsl", "xsd");

    static boolean supported(String ext) {
        return L_C.contains(ext) || L_HASH.contains(ext) || L_MARK.contains(ext) || ext.equals("sql") || ext.equals("json") || ext.equals("css") || ext.equals("scss");
    }

    static CharSequence apply(String s, String ext, boolean night) {
        if (s.length() > 20000 || !supported(ext)) return s;
        int[] col = night ? NIGHT : DAY;
        try {
            SpannableString sp = new SpannableString(s);
            Pattern p; int[] map;
            if (L_C.contains(ext)) { p = C_LIKE; map = new int[]{0, 1, 2, 3, 4}; }
            else if (L_HASH.contains(ext)) { p = HASH; map = new int[]{0, 1, 2, 3}; }
            else if (ext.equals("sql")) { p = SQL; map = new int[]{0, 1, 2, 3}; }
            else if (L_MARK.contains(ext)) { p = MARKUP; map = new int[]{0, 4, 1, 5}; }
            else if (ext.equals("json")) { p = JSON; map = new int[]{1, 5, 2, 3}; }
            else { p = CSS; map = new int[]{0, 1, 2, 5, 3}; }
            Matcher m = p.matcher(s);
            boolean json = p == JSON;
            while (m.find()) {
                for (int g = 1; g <= m.groupCount(); g++) {
                    if (m.group(g) == null) continue;
                    if (json && g == 2) continue;
                    int slot = map[g - 1];
                    if (json && g == 1 && m.group(2) != null) slot = 5;   // "key":
                    else if (json && g == 1) slot = 1;
                    sp.setSpan(new ForegroundColorSpan(col[slot]), m.start(g), m.end(g), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                }
            }
            return sp;
        } catch (Throwable t) {
            return s;
        }
    }
}
