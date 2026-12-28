package com.byteplugins.unitydiff.ui;

import com.byteplugins.unitydiff.core.Change.Component;
import com.byteplugins.unitydiff.core.Change.Field;
import com.byteplugins.unitydiff.core.Change.Kind;
import com.byteplugins.unitydiff.core.Change.Obj;
import com.byteplugins.unitydiff.core.Change.Quiet;
import com.byteplugins.unitydiff.core.Change.State;
import com.byteplugins.unitydiff.core.Change.Status;
import com.byteplugins.unitydiff.core.Names;
import com.byteplugins.unitydiff.core.SceneDiff;
import com.byteplugins.unitydiff.core.Value;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All wording of the viewer. The core reports enums; this is the only place that turns them into Turkish. */
final class Words {
    private Words() {}

    static final String BY_CHANGE = "Değişikliğe göre", BY_HIERARCHY = "Hiyerarşiye göre";
    static final String UNCHANGED = "Değişmeyen alanlar", MINOR = "Önemsiz farklar";
    static final String BEFORE = "Önce", AFTER = "Sonra", ABSENT = "Yoktu", DELETED = "Silindi";
    static final String ALL_EXPLAINED = "Tüm metin farkları açıklandı", HINT = "Çift tık: metin diff’inde satıra git";
    static final String SETTINGS = "Sahne ayarları", EMBEDDED = "Dosyaya gömülü asset’ler";

    static final String IN_PREFAB = "prefab dosyasında değişti";
    static final String NO_UNCHANGED = "Gösterilecek değişmeyen alan yok. Model dosyalarındaki alanlar okunamıyor.";

    private static final Pattern COUNT = Pattern.compile("(\\d+) elements(?:, (\\d+) changed)?");
    private static final Pattern GRADIENT = Pattern.compile("(\\S+) colors, (\\S+) alphas");

    static String title(Component c, int times) {
        String part = times > 1 ? "  (modelin " + times + " parçası)" : "  (modelin bir parçası)";
        return type(c.classId, c.type) + (c.child.isEmpty() ? c.childUnknown ? part : "" : "  @ " + c.child);
    }

    static String type(int classId, String type) {
        if (classId == 1) return "GameObject";
        if (classId == 1001) return "Prefab instance";
        return Names.label(type) + (classId == 114 ? " (Script)" : "");
    }

    static String text(Value v) {
        if (v == null) return "";
        if (v == Value.MIXED) return "Objelerde farklı";
        switch (v.type()) {
            case BOOL -> {
                return v.text().equals("On") ? "Açık" : v.text().equals("Off") ? "Kapalı" : v.text();
            }
            case PREFAB -> {
                return "prefab değeri";
            }
            case LIST -> {
                if (v.text().equals("Empty")) return "Boş";
                Matcher m = COUNT.matcher(v.text());
                return m.matches() ? m.group(1) + " eleman" + (m.group(2) == null ? "" : ", " + m.group(2) + " farklı") : v.text();
            }
            case GRADIENT -> {
                Matcher m = GRADIENT.matcher(v.text());
                return m.matches() ? m.group(1) + " renk, " + m.group(2) + " saydamlık" : v.text();
            }
            default -> {
                return v.text();
            }
        }
    }

    static String quiet(Quiet q) {
        return switch (q) {
            case DERIVED -> "Unity’nin hesapladığı değer";
            case PRECISION -> "Hassasiyet farkı, sonuç aynı";
            case SAME_AS_PREFAB -> "Değer prefab ile aynı, etkisi yok";
            case ORDER -> "Yalnızca yazılış sırası değişti";
            case BOOKKEEPING -> "Unity’nin iç kaydı";
            case UNITY_UPGRADE -> "Unity sürümü değişince gelen fark";
            case FORMATTING -> "Yalnızca satır düzeni değişti";
        };
    }

    static String quietName(Quiet q) {
        return switch (q) {
            case DERIVED -> "Hesaplanan değer";
            case PRECISION -> "Hassasiyet farkı";
            case SAME_AS_PREFAB -> "Etkisiz override";
            case ORDER -> "Yazılış sırası";
            case BOOKKEEPING -> "İç kayıt";
            case UNITY_UPGRADE -> "Unity sürüm farkı";
            case FORMATTING -> "Satır düzeni";
        };
    }

    /** Why a list is empty. */
    static String nothing(SceneDiff.Result r) {
        if (!r.raw.isEmpty()) return "Yalnızca ham değişiklikler var, “" + BY_CHANGE + "” görünümünde listeleniyor.";
        if (!r.objects.isEmpty()) return "Yalnızca önemsiz farklar var. Görmek için “" + MINOR + "”ı aç.";
        return r.layoutLines > 0 || r.reordered ? "Yalnızca dosyanın yazılışı değişmiş, değerler aynı." : "İki sürüm arasında fark yok.";
    }

    static String capital(String s) {
        return s.substring(0, 1).toUpperCase(java.util.Locale.of("tr")) + s.substring(1);
    }

    static String objects(int n) {
        return n + " obje";
    }

    /** Short right-hand note of an object in the hierarchy. */
    static String badge(Obj o) {
        if (o.kind == Kind.PREFAB_INSTANCE && o.status != Status.CHANGED) return "prefab";
        if (o.status != Status.CHANGED) return "";
        List<Component> v = o.components.stream().filter(Component::visible).toList();
        if (v.isEmpty()) return "önemsiz";
        long types = v.stream().map(c -> c.type + c.child).distinct().count();
        String s = types > 1 ? types + " component" : v.get(0).classId == 1 ? activeOnly(v.get(0)) : Names.label(v.get(0).type);
        return o.kind == Kind.PREFAB_INSTANCE ? "prefab, " + s : s;
    }

    private static String activeOnly(Component c) {
        List<Field> f = c.fields().stream().filter(x -> x.quiet == null).toList();
        if (f.size() == 1 && f.get(0).path.equals("m_IsActive") && f.get(0).after != null) return f.get(0).after.text().equals("Off") ? "kapatıldı" : "açıldı";
        return "GameObject";
    }

    /** Right-hand note of a component header. */
    static String note(Component c) {
        if (c.status == Status.ADDED) return "yeni component";
        if (c.status == Status.REMOVED) return "component silindi";
        int n = 0, override = 0, reverted = 0, script = 0;
        for (Field f : c.fields()) {
            if (f.quiet != null) continue;
            n++;
            if (f.state == State.OVERRIDE_ADDED || f.state == State.OVERRIDE_CHANGED) override++;
            else if (f.state == State.OVERRIDE_REMOVED) reverted++;
            else if (f.state == State.SCRIPT_ADDED || f.state == State.SCRIPT_REMOVED || f.state == State.SCRIPT_RENAMED) script++;
        }
        if (n == 0) return "önemsiz";
        if (n == override) return "override";
        if (n == reverted) return "override kaldırıldı";
        return script == 0 ? n + " alan" : script == n ? n + " alan, script kaynaklı" : n + " alan, " + script + " script kaynaklı";
    }
}
