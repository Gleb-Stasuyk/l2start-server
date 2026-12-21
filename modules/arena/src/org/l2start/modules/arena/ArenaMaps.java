package org.l2start.modules.arena;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Arena maps (pure, no Mobius types: unit tested). Every map is fought in its own copy of the
 * PvP instance template, so only coordinates matter: two facing team starts and the bounds a
 * fighter may not leave. The Coliseum is special: its starts and pit zone come from the old
 * StartA / StartB / MatchZone keys, so existing configs keep working.
 */
public final class ArenaMaps {
    /** The id of the map built from StartA / StartB / MatchZone. */
    public static final String COLISEUM = "coliseum";
    /** Most players per side the arena allows (PartyMaxSize is capped at 9). */
    public static final int MAX_SIDE = 9;

    /** One arena map: id, team starts, bounds box (inclusive), spacing between team mates on the start line. */
    public record ArenaMap(String id, ArenaRules.Point a, ArenaRules.Point b, int xMin, int xMax, int yMin, int yMax, int zMin, int zMax, int spacing, boolean zoneBounds) {
        public ArenaMap {
            if ((id == null) || id.isBlank()) {
                throw new IllegalArgumentException("map id is empty");
            }
            if ((xMin >= xMax) || (yMin >= yMax) || (zMin >= zMax)) {
                throw new IllegalArgumentException("map " + id + ": bounds must be min < max");
            }
            if ((spacing < 20) || (spacing > 200)) {
                throw new IllegalArgumentException("map " + id + ": spacing must be 20..200");
            }
            if ((a.x() == b.x()) && (a.y() == b.y())) {
                throw new IllegalArgumentException("map " + id + ": starts a and b are the same point");
            }
        }

        /** Inside the bounds box (the Coliseum also checks its pit zone, see ArenaMatches). */
        public boolean inside(int x, int y, int z) {
            return (x >= xMin) && (x <= xMax) && (y >= yMin) && (y <= yMax) && (z >= zMin) && (z <= zMax);
        }

        /**
         * Where team mate number i of side s (0 = a, 1 = b) stands: on a line through the side's start,
         * across the a-b axis, alternating left/right (0, +1, -1, +2, -2 ... times spacing). Heading faces the other start.
         */
        public ArenaRules.Point member(int side, int i) {
            final ArenaRules.Point from = side == 0 ? a : b;
            final ArenaRules.Point to = side == 0 ? b : a;
            final double dx = to.x() - from.x();
            final double dy = to.y() - from.y();
            final double len = Math.hypot(dx, dy);
            final int off = memberOffset(i, spacing);
            final int x = (int) Math.round(from.x() + ((-dy / len) * off));
            final int y = (int) Math.round(from.y() + ((dx / len) * off));
            return new ArenaRules.Point(x, y, from.z(), heading(dx, dy));
        }
    }

    private final Map<String, ArenaMap> maps;

    public ArenaMaps(Map<String, ArenaMap> maps) {
        this.maps = Collections.unmodifiableMap(new LinkedHashMap<>(maps));
    }

    public ArenaMap get(String id) {
        return id == null ? null : maps.get(id.trim().toLowerCase(Locale.ROOT));
    }

    public Set<String> ids() {
        return maps.keySet();
    }

    /** 0, +1, -1, +2, -2 ... times spacing. */
    public static int memberOffset(int i, int spacing) {
        return ((i + 1) / 2) * spacing * ((i % 2) == 0 ? 1 : -1);
    }

    /** L2 heading (0..65535, 0 = +x, 16384 = +y) of a direction. */
    public static int heading(double dx, double dy) {
        double h = (Math.atan2(dy, dx) * 65536.0) / (2 * Math.PI);
        if (h < 0) {
            h += 65536;
        }
        return ((int) Math.round(h)) & 0xFFFF;
    }

    /** The enabled pool in config order: known ids only, de-duplicated; unknown ids are returned in {@code unknown}. */
    public List<String> pool(List<String> configured, List<String> unknown) {
        final List<String> out = new ArrayList<>();
        for (String raw : configured) {
            final String id = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) {
                continue;
            }
            if (!maps.containsKey(id)) {
                if (unknown != null) {
                    unknown.add(id);
                }
            } else if (!out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * A random map of the pool, not one of {@code avoid} when the pool has another choice
     * (so a party does not get the same map twice in a row). Empty pool: the Coliseum.
     */
    public static String pick(List<String> pool, Set<String> avoid, Random rnd) {
        if (pool.isEmpty()) {
            return COLISEUM;
        }
        final List<String> fresh = new ArrayList<>();
        for (String id : pool) {
            if ((avoid == null) || !avoid.contains(id)) {
                fresh.add(id);
            }
        }
        final List<String> from = fresh.isEmpty() ? pool : fresh;
        return from.get(rnd.nextInt(from.size()));
    }

    /** Problems of a map for a 9 vs 9 fight: every team mate start inside the bounds, both sides apart. Empty = fine. */
    public static List<String> check(ArenaMap m) {
        final List<String> bad = new ArrayList<>();
        for (int s = 0; s < 2; s++) {
            for (int i = 0; i < MAX_SIDE; i++) {
                final ArenaRules.Point p = m.member(s, i);
                if (!m.inside(p.x(), p.y(), p.z())) {
                    bad.add(m.id() + ": side " + s + " member " + i + " at " + p.x() + "," + p.y() + "," + p.z() + " is outside the bounds");
                }
            }
        }
        if (m.a().distance2dSq(m.b().x(), m.b().y()) < (500L * 500L)) {
            bad.add(m.id() + ": starts are closer than 500");
        }
        return bad;
    }

    /** Reads data/maps.xml and adds the Coliseum built from the old keys. */
    public static ArenaMaps load(Path file, ArenaRules.Point coliseumA, ArenaRules.Point coliseumB) throws Exception {
        try (InputStream in = Files.newInputStream(file)) {
            return load(in, coliseumA, coliseumB);
        }
    }

    public static ArenaMaps load(InputStream in, ArenaRules.Point coliseumA, ArenaRules.Point coliseumB) throws Exception {
        final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        final Element root = f.newDocumentBuilder().parse(in).getDocumentElement();
        final Map<String, ArenaMap> out = new LinkedHashMap<>();
        final NodeList list = root.getElementsByTagName("map");
        for (int i = 0; i < list.getLength(); i++) {
            final Element e = (Element) list.item(i);
            final String id = e.getAttribute("id").trim().toLowerCase(Locale.ROOT);
            if (id.equals(COLISEUM)) {
                final Element bx = child(e, "bounds");
                out.put(id, new ArenaMap(id, coliseumA, coliseumB, num(bx, "xMin"), num(bx, "xMax"), num(bx, "yMin"), num(bx, "yMax"), num(bx, "zMin"), num(bx, "zMax"), e.hasAttribute("spacing") ? num(e, "spacing") : 80, true));
                continue;
            }
            if (out.containsKey(id)) {
                throw new IllegalArgumentException("map " + id + " is defined twice");
            }
            final Element a = child(e, "a");
            final Element b = child(e, "b");
            final Element bx = child(e, "bounds");
            final ArenaRules.Point pa = new ArenaRules.Point(num(a, "x"), num(a, "y"), num(a, "z"), 0);
            final ArenaRules.Point pb = new ArenaRules.Point(num(b, "x"), num(b, "y"), num(b, "z"), 0);
            out.put(id, new ArenaMap(id, pa, pb, num(bx, "xMin"), num(bx, "xMax"), num(bx, "yMin"), num(bx, "yMax"), num(bx, "zMin"), num(bx, "zMax"), e.hasAttribute("spacing") ? num(e, "spacing") : 80, false));
        }
        if (!out.containsKey(COLISEUM)) {
            throw new IllegalArgumentException("maps.xml has no coliseum map");
        }
        return new ArenaMaps(out);
    }

    private static Element child(Element e, String tag) {
        final NodeList l = e.getElementsByTagName(tag);
        if (l.getLength() != 1) {
            throw new IllegalArgumentException("map " + e.getAttribute("id") + " needs exactly one <" + tag + ">");
        }
        return (Element) l.item(0);
    }

    private static int num(Element e, String attr) {
        final String v = e.getAttribute(attr).trim();
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("<" + e.getTagName() + "> " + attr + "='" + v + "' is not an integer", ex);
        }
    }
}
