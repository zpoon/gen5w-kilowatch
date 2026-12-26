package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An export is often posted in a public issue: the owner's names for places and presets become "Place 1",
 * "Preset 1" (the same one everywhere, so the logs still fit together), and addresses are left out.
 */
public final class Redact {
    /** the names Kilowatch comes with that say nothing about the owner */
    private static final List<String> PLAIN = Arrays.asList("", "Anywhere else", "Daily", "Road trip", "Battery care", "Quiet");
    private static final Pattern ADDRESS = Pattern.compile("https?://\\S+|(?<![\\d.])\\d{1,3}(\\.\\d{1,3}){3}(?![\\d.])(:\\d+)?");

    private final Map<String, String> names = new LinkedHashMap<String, String>();
    private int places, presets;
    private Pattern all;

    public void place(String name) { if (add(name, "Place " + (places + 1))) places++; }
    public void preset(String name) { if (add(name, "Preset " + (presets + 1))) presets++; }

    private boolean add(String name, String as) {
        if (name == null) return false;
        String n = name.trim();
        if (PLAIN.contains(n) || names.containsKey(n)) return false;
        names.put(n, as);
        String logged = n.replace(',', ' ').trim();   // as the logs write it
        if (!names.containsKey(logged)) names.put(logged, as);
        all = null;
        return true;
    }

    /** which columns of a file hold names; null: it's no table */
    private static int[] columns(String file) {
        return file.equals(Sessions.LOG) ? new int[] { 9, 10 } : file.equals(Habits.LOG) ? new int[] { 2 } : file.equals(Drives.LOG) ? new int[] { 12, 13 } : null;
    }

    /** the names in a log that aren't among the owner's any more: places renamed or deleted since */
    public void learn(String file, String line) {
        int[] c = columns(file);
        if (c == null) return;
        String[] p = line.split(",", -1);
        for (int k : c) if (k < p.length) place(p[k]);
    }

    /** a line of that file as it goes on the drive */
    public String line(String file, String line) {
        int[] c = columns(file);
        if (c == null) return text(line);
        String[] p = line.split(",", -1);
        for (int k : c) if (k < p.length && names.containsKey(p[k].trim())) p[k] = names.get(p[k].trim());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < p.length; i++) b.append(i > 0 ? "," : "").append(p[i]);
        return b.toString();
    }

    private String text(String line) {
        line = ADDRESS.matcher(line).replaceAll("(address)");
        if (names.isEmpty()) return line;
        if (all == null) {   // the longest first: "Home office" before "Home"
            List<String> l = new ArrayList<String>(names.keySet());
            Collections.sort(l, new Comparator<String>() { public int compare(String a, String b) { return b.length() - a.length(); } });
            StringBuilder b = new StringBuilder("(?<![\\p{L}\\p{N}])(");
            for (int i = 0; i < l.size(); i++) b.append(i > 0 ? "|" : "").append(Pattern.quote(l.get(i)));
            all = Pattern.compile(b.append(")(?![\\p{L}\\p{N}])").toString());
        }
        Matcher m = all.matcher(line);
        StringBuffer o = new StringBuffer();
        while (m.find()) m.appendReplacement(o, Matcher.quoteReplacement(names.get(m.group(1))));
        return m.appendTail(o).toString();
    }
}
