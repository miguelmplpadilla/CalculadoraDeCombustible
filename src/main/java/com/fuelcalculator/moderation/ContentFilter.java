package com.fuelcalculator.moderation;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Filtro de lenguaje para los textos que escriben los usuarios.
 * <p>
 * Además de las palabras malsonantes de {@code moderation/blocked-words.txt}, detecta los trucos
 * habituales para colarlas:
 * <ul>
 *   <li>Mayúsculas, tildes y letras repetidas: "PÚÚÚTA", "mieeerda".</li>
 *   <li>Números y símbolos en lugar de letras (leetspeak): "p0ll4", "m1erd@", "$h1t", "|)ick".</li>
 *   <li>Letras separadas o tapadas: "p.u.t.a", "p u t a", "pu-ta", "m**rda", "f#ck".</li>
 *   <li>Juegos fonéticos: "kabron", "bolludo"→"boludo", "weon", "sorra".</li>
 *   <li>Palabras al revés: "atup", "adreim".</li>
 *   <li>Palabras pegadas: "hijodeputa", "hijo de puta".</li>
 *   <li>Letras de otros alfabetos que parecen latinas (cirílico, griego), letras "de adorno"
 *       (𝓹𝓾𝓽𝓪, ｐｕｔａ) y caracteres invisibles.</li>
 *   <li>Dibujos con símbolos, enlaces, correos y textos con demasiados símbolos.</li>
 * </ul>
 * Para no bloquear coches reales (Mitsubishi Pajero, Mazda Laputa...), las palabras que aparecen en
 * los nombres oficiales del catálogo se permiten (ver {@link #setAllowedWords}).
 */
@Component
public class ContentFilter {

    public record Result(boolean allowed, String reason) {
        static final Result OK = new Result(true, null);

        static Result blocked(String reason) {
            return new Result(false, reason);
        }
    }

    static final String REASON_LANGUAGE = "El texto contiene lenguaje no permitido.";
    static final String REASON_LINKS = "No se permiten enlaces ni direcciones de correo.";
    static final String REASON_SYMBOLS = "El texto tiene demasiados símbolos o caracteres repetidos.";
    static final String REASON_ALPHABET = "Usa solo letras del alfabeto latino.";

    private enum MatchType { EXACT, PREFIX, CONTAINS }

    private record Entry(String word, MatchType type) {
    }

    private static final Pattern INVISIBLE = Pattern.compile("[\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern LINK = Pattern.compile(
            "(?i)(https?://|www\\.|\\b[\\w-]+\\.(com|es|net|org|io|info|xyz|ly|me|tk|ru|cn)\\b|[\\w.+-]+@[\\w-]+\\.[a-z]{2,})");
    /** Dibujos típicos: 8===D, (.)(.), ( . Y . ) */
    private static final Pattern SYMBOL_ART = Pattern.compile("[8B]\\s*[=~-]{2,}\\s*[D>]|\\(\\s*\\.\\s*\\)\\s*\\(\\s*\\.\\s*\\)|\\(\\s*\\.\\s*[Yy]\\s*\\.\\s*\\)");
    private static final Pattern REPEATED_SYMBOL = Pattern.compile("([^\\p{L}\\p{N}\\s])\\1{2,}");
    private static final Pattern REPEATED_LETTER = Pattern.compile("(\\p{L})\\1{4,}");
    private static final Pattern RUN_3_PLUS = Pattern.compile("(.)\\1{2,}");
    private static final Pattern RUN_2_PLUS = Pattern.compile("(.)\\1+");
    /** Caracteres que tapan una letra: m**rda, f#ck. */
    private static final String WILDCARDS = "*#?";

    /** Letras de otros alfabetos que se parecen a las latinas. */
    private static final Map<Character, Character> HOMOGLYPHS = homoglyphs();
    /** Números y símbolos usados como letras. El 1 y la | pueden ser "i" o "l": se prueban las dos. */
    private static final Map<Character, String> LEET = Map.ofEntries(
            Map.entry('0', "o"), Map.entry('1', "il"), Map.entry('3', "e"), Map.entry('4', "a"),
            Map.entry('5', "s"), Map.entry('6', "g"), Map.entry('7', "t"), Map.entry('8', "b"),
            Map.entry('9', "g"), Map.entry('2', "z"), Map.entry('@', "a"), Map.entry('$', "s"),
            Map.entry('€', "e"), Map.entry('£', "l"), Map.entry('!', "i"), Map.entry('¡', "i"),
            Map.entry('|', "li"), Map.entry('+', "t"), Map.entry('©', "c"), Map.entry('®', "r"),
            Map.entry('ß', "ss"), Map.entry('µ', "u"), Map.entry('¥', "y"), Map.entry('<', "c"),
            Map.entry('(', "c"), Map.entry('{', "c"), Map.entry('[', "c"));

    private final List<Entry> entries;
    private final Set<String> exact = new HashSet<>();
    private volatile Set<String> allowedWords = Set.of();

    /** Usa la lista por defecto ({@code moderation/blocked-words.txt}). */
    public ContentFilter() {
        this(readDefaultList());
    }

    /** Para tests o listas personalizadas: mismas reglas de formato que el fichero. */
    public ContentFilter(List<String> lines) {
        List<Entry> parsed = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            MatchType type = MatchType.CONTAINS;
            if (line.startsWith("=")) {
                type = MatchType.EXACT;
                line = line.substring(1);
            } else if (line.startsWith("^")) {
                type = MatchType.PREFIX;
                line = line.substring(1);
            }
            // La lista pasa por la misma normalización que los textos, así ambos se comparan igual
            String word = phonetic(lettersOnly(basic(line)));
            if (word.isEmpty()) continue;
            if (type == MatchType.CONTAINS && word.length() < 5) {
                type = MatchType.EXACT;   // las cortas por "contiene" darían falsos positivos (vehículo -> culo)
            }
            parsed.add(new Entry(word, type));
            if (type == MatchType.EXACT) exact.add(word);
        }
        this.entries = List.copyOf(parsed);
    }

    /**
     * Palabras que se permiten aunque coincidan con la lista (p. ej. todas las palabras de los nombres
     * de marcas y modelos reales del catálogo).
     */
    public void setAllowedWords(Collection<String> words) {
        Set<String> allowed = new HashSet<>();
        for (String w : words) {
            for (String token : basic(w).split("\\s+")) {
                String t = phonetic(lettersOnly(token));
                if (t.length() >= 3) allowed.add(t);
            }
        }
        this.allowedWords = Set.copyOf(allowed);
    }

    // ------------------------------------------------------------------ comprobación

    public Result check(String text) {
        if (text == null || text.isBlank()) return Result.OK;

        String visible = INVISIBLE.matcher(text).replaceAll("");
        if (LINK.matcher(visible).find()) return Result.blocked(REASON_LINKS);
        if (SYMBOL_ART.matcher(visible).find()) return Result.blocked(REASON_LANGUAGE);
        if (REPEATED_SYMBOL.matcher(visible).find() || REPEATED_LETTER.matcher(visible).find()) {
            return Result.blocked(REASON_SYMBOLS);
        }
        if (symbolCount(visible) >= 3 && symbolRatio(visible) > 0.4) return Result.blocked(REASON_SYMBOLS);

        String normalized = basic(visible);
        if (hasNonLatinLetters(normalized)) return Result.blocked(REASON_ALPHABET);

        List<String> rawTokens = new ArrayList<>();
        for (String t : normalized.split("\\s+")) {
            if (!t.isEmpty()) rawTokens.add(t);
        }

        // 1) Cada palabra por separado
        List<Set<String>> tokenForms = new ArrayList<>();
        for (String raw : rawTokens) {
            if (hasWildcard(raw) && matchesMasked(raw)) return Result.blocked(REASON_LANGUAGE);
            Set<String> forms = forms(raw);
            tokenForms.add(forms);
            if (isAllowed(forms)) continue;
            for (String form : forms) {
                if (matchesWord(form) || matchesReversed(form)) return Result.blocked(REASON_LANGUAGE);
            }
        }

        // 2) Letras sueltas o trozos cortos juntos: "p u t a", "pu ta", "m i e r d a"
        StringBuilder run = new StringBuilder();
        int runTokens = 0;
        for (int i = 0; i <= tokenForms.size(); i++) {
            String shortest = i < tokenForms.size() ? shortest(tokenForms.get(i)) : null;
            if (shortest != null && shortest.length() <= 2 && !shortest.isEmpty()) {
                run.append(shortest);
                runTokens++;
                continue;
            }
            if (runTokens >= 2) {
                for (String form : variants(run.toString())) {
                    if (matchesWord(form) || matchesReversed(form)) return Result.blocked(REASON_LANGUAGE);
                }
            }
            run.setLength(0);
            runTokens = 0;
        }

        // 3) Todo el texto pegado, para frases ("hijo de puta") y palabras partidas ("mier da")
        StringBuilder joined = new StringBuilder();
        for (Set<String> forms : tokenForms) {
            joined.append(shortest(forms));
        }
        for (String form : variants(joined.toString())) {
            if (containsLongWord(form)) return Result.blocked(REASON_LANGUAGE);
        }
        return Result.OK;
    }

    private boolean isAllowed(Set<String> forms) {
        Set<String> allowed = allowedWords;
        for (String f : forms) {
            if (allowed.contains(f)) return true;
        }
        return false;
    }

    private boolean matchesWord(String word) {
        if (word.isEmpty()) return false;
        if (exact.contains(word)) return true;
        for (Entry e : entries) {
            switch (e.type()) {
                case PREFIX -> { if (word.startsWith(e.word())) return true; }
                case CONTAINS -> { if (word.contains(e.word())) return true; }
                default -> { }
            }
        }
        return false;
    }

    /**
     * Palabras escritas al revés ("atup", "adreim"). Solo palabras completas de 4 letras o más: buscar
     * trozos al revés daría falsos positivos ("Garros" al revés contiene "sorra").
     */
    private boolean matchesReversed(String word) {
        if (word.length() < 4) return false;
        String reversed = reverse(word);
        for (Entry e : entries) {
            if (reversed.equals(e.word())) return true;
            if (e.type() == MatchType.PREFIX && reversed.startsWith(e.word())) return true;
        }
        return false;
    }

    private boolean containsLongWord(String text) {
        for (Entry e : entries) {
            if (e.type() != MatchType.EXACT && e.word().length() >= 5 && text.contains(e.word())) {
                return true;
            }
        }
        return false;
    }

    /** "m**rda", "f#ck", "p*ta": cada símbolo tapa una letra. */
    private boolean matchesMasked(String raw) {
        // Se normaliza la palabra entera (con un marcador en cada hueco) y luego cada hueco pasa a ser "."
        final char hole = '\u0002';
        StringBuilder sb = new StringBuilder();
        int letters = 0;
        for (char c : raw.toCharArray()) {
            if (WILDCARDS.indexOf(c) >= 0) {
                sb.append(hole);
            } else {
                String mapped = leetSingle(c);
                if (mapped == null) continue;
                sb.append(mapped);
                letters++;
            }
        }
        if (letters < 2) return false;
        String masked = phonetic(sb.toString()).replace(hole, '.');
        Pattern whole = Pattern.compile(masked);
        for (Entry e : entries) {
            if (whole.matcher(e.word()).matches()) return true;
            // "g*lipollas" empieza por la raíz "gilipo"
            if (e.type() == MatchType.PREFIX && masked.length() >= e.word().length()
                    && Pattern.matches(masked.substring(0, e.word().length()), e.word())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ normalización

    /** Invisibles fuera, letras "de adorno" a normales, minúsculas, sin tildes (salvo la ñ), homoglifos a latino. */
    static String basic(String s) {
        String t = INVISIBLE.matcher(s).replaceAll("");
        t = Normalizer.normalize(t, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(t.length());
        for (char c : t.toCharArray()) {
            sb.append(HOMOGLYPHS.getOrDefault(c, c));
        }
        t = sb.toString().replace('ñ', '\u0001');
        t = MARKS.matcher(Normalizer.normalize(t, Normalizer.Form.NFD)).replaceAll("");
        return t.replace('\u0001', 'ñ');
    }

    /** Todas las formas a comparar de una palabra: con los números/símbolos como letras y con letras repetidas reducidas. */
    private static Set<String> forms(String rawToken) {
        Set<String> result = new LinkedHashSet<>();
        boolean hasLetter = rawToken.chars().anyMatch(Character::isLetter);
        List<String> spellings = hasLetter ? leetSpellings(rawToken) : List.of();
        for (String s : spellings) {
            result.addAll(variants(phonetic(lettersOnly(s))));
        }
        result.remove("");
        return result;
    }

    /** "p0ll4" -> ["polla"]; "1d10t4" -> varias, porque el 1 puede ser i o l. */
    private static List<String> leetSpellings(String token) {
        List<StringBuilder> out = new ArrayList<>();
        out.add(new StringBuilder());
        for (char c : token.toCharArray()) {
            // La "v" también se usa como "u" (fvck)
            String options = c == 'v' ? "vu" : Character.isLetter(c) ? String.valueOf(c) : LEET.get(c);
            if (options == null) {
                continue;   // separador: puntos, guiones, comillas...
            }
            if (options.length() == 1 || c == 'ß') {
                for (StringBuilder sb : out) sb.append(options);
            } else if (out.size() < 16) {
                List<StringBuilder> next = new ArrayList<>();
                for (StringBuilder sb : out) {
                    for (char o : options.toCharArray()) next.add(new StringBuilder(sb).append(o));
                }
                out = next;
            } else {
                for (StringBuilder sb : out) sb.append(options.charAt(0));
            }
        }
        return out.stream().map(StringBuilder::toString).toList();
    }

    private static String leetSingle(char c) {
        if (Character.isLetter(c)) return String.valueOf(c);
        String o = LEET.get(c);
        return o == null ? null : o.substring(0, 1);
    }

    private static String lettersOnly(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (Character.isLetter(c)) sb.append(c);
        }
        return sb.toString();
    }

    /** Sonidos equivalentes: ck/k/q -> c, v -> b, z -> s, y -> i, w -> u, ny -> ñ. */
    static String phonetic(String s) {
        return s.replace("ny", "ñ").replace("ck", "c")
                .replace('k', 'c').replace('q', 'c')
                .replace('v', 'b').replace('z', 's')
                .replace('y', 'i').replace('w', 'u');
    }

    /** Letras repetidas: "puuuuta" -> "puuta" y "puta". Las dobles legítimas se conservan en la primera. */
    private static Set<String> variants(String s) {
        Set<String> v = new LinkedHashSet<>();
        v.add(RUN_3_PLUS.matcher(s).replaceAll("$1$1"));
        v.add(RUN_2_PLUS.matcher(s).replaceAll("$1"));
        return v;
    }

    private static String shortest(Set<String> forms) {
        String best = "";
        for (String f : forms) {
            if (best.isEmpty() || f.length() < best.length()) best = f;
        }
        return best;
    }

    private static String reverse(String s) {
        return new StringBuilder(s).reverse().toString();
    }

    private static boolean hasWildcard(String s) {
        for (char c : s.toCharArray()) {
            if (WILDCARDS.indexOf(c) >= 0) return true;
        }
        return false;
    }

    private static boolean hasNonLatinLetters(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.isLetter(cp) && Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static int symbolCount(String s) {
        int n = 0;
        for (char c : s.toCharArray()) {
            if (!Character.isWhitespace(c) && !Character.isLetterOrDigit(c)) n++;
        }
        return n;
    }

    private static double symbolRatio(String s) {
        int symbols = 0;
        int total = 0;
        for (char c : s.toCharArray()) {
            if (Character.isWhitespace(c)) continue;
            total++;
            if (!Character.isLetterOrDigit(c)) symbols++;
        }
        return total == 0 ? 0 : (double) symbols / total;
    }

    private static Map<Character, Character> homoglyphs() {
        Map<Character, Character> m = new HashMap<>();
        // Cirílico
        String cyr = "аеорсухіјѕԁԛԝкмнтвгплиьъ";
        String lat = "aeopcyxijsdqwkmhtbrnnibb";
        for (int i = 0; i < cyr.length(); i++) m.put(cyr.charAt(i), lat.charAt(i));
        // Griego
        String gr = "αβεηικνορτυχωζ";
        String gl = "abenikvoptuxwz";
        for (int i = 0; i < gr.length(); i++) m.put(gr.charAt(i), gl.charAt(i));
        return Map.copyOf(m);
    }

    private static List<String> readDefaultList() {
        try (InputStream in = ContentFilter.class.getResourceAsStream("/moderation/blocked-words.txt")) {
            if (in == null) throw new IllegalStateException("Falta moderation/blocked-words.txt");
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
