package littlejlib.jacli.query;

import module java.base;
import littlejlib.jacli.core.*;

/**
 * A symbol spec resolved against a store. Keys without declarations are kept, because a reference to
 * something declared in a dependency is still a reference worth reporting.
 * <p>
 * {@code specKeys} is what the spec itself matched; {@code keys} is that plus any override chain the
 * caller asked to include. Ambiguity is a property of the SPEC and must be judged on {@code specKeys}
 * alone — judging it on {@code keys} made {@code --overrides} refuse every symbol that actually had
 * overrides, which is every symbol the flag exists for, and then offer the failing input as the fix.
 */
public record SymbolTarget(List<Decl> decls, List<String> specKeys, List<String> keys,
                           List<String> unresolvedKeys) {

    public boolean isEmpty() { return keys.isEmpty() && unresolvedKeys.isEmpty(); }

    public boolean isAmbiguous() { return specKeys.size() > 1; }

    public int expandedBy() { return keys.size() - specKeys.size(); }

    public Decl primary() { return decls.isEmpty() ? null : decls.getFirst(); }

    /**
     * {@code Type#member} where Type only inherits the member: in Java it is still Type's member, so the
     * spec is re-aimed at the nearest supertype that declares it. Generated accessors made this common:
     * {@code JarSection#getSources} lives in the generated {@code JarSection_A}, and "no symbol matched"
     * on a getter every caller uses read as a broken index (PRP jacli-C). Walks breadth first so the
     * nearest declaration wins, as overriding does.
     */
    static List<Spec> inherited(Store store, Spec spec, Opts opts) {
        if (!spec.isMember() || spec.typeSpec() == null) return List.of();
        var frontier = store.allDecls().filter(d -> d.kind().isType() && new Spec(spec.typeSpec(), spec.typeSpec(), null, null).matches(d))
                .map(Decl::key).toList();
        var seen = new HashSet<>(frontier);
        for (int depth = 0; depth < 8 && !frontier.isEmpty(); depth++) {
            var next = new ArrayList<String>();
            for (var t : frontier) for (var s : store.supersOf(t)) if (seen.add(s)) next.add(s);
            var found = next.stream()
                    .map(s -> new Spec(spec.raw(), s, spec.memberName(), spec.params()))
                    .filter(s -> !store.declsMatching(s, opts).isEmpty())
                    .toList();
            if (!found.isEmpty()) return found;
            frontier = next;
        }
        return List.of();
    }

    /** The declarations a spec names, falling back to the nearest supertype that declares an inherited member. */
    public static List<Decl> declsOrInherited(Store store, Spec spec, Opts opts) {
        var decls = store.declsMatching(spec, opts);
        if (!decls.isEmpty()) return decls;
        return inherited(store, spec, opts).stream().flatMap(s -> store.declsMatching(s, opts).stream()).distinct().toList();
    }

    public static SymbolTarget resolve(Store store, Spec spec, Opts opts) {
        var specKeys = new LinkedHashSet<String>();
        var decls = store.declsMatching(spec, opts);
        if (decls.isEmpty()) {
            var inherited = inherited(store, spec, opts);
            if (!inherited.isEmpty()) {
                var ds = new ArrayList<Decl>();
                var sk = new LinkedHashSet<String>();
                var ks = new LinkedHashSet<String>();
                var us = new LinkedHashSet<String>();
                for (var s : inherited) {
                    var t = resolve(store, s, opts);
                    ds.addAll(t.decls());
                    sk.addAll(t.specKeys());
                    ks.addAll(t.keys());
                    us.addAll(t.unresolvedKeys());
                }
                return new SymbolTarget(ds, List.copyOf(sk), List.copyOf(ks), List.copyOf(us));
            }
        }
        decls.stream().map(Decl::key).filter(Objects::nonNull).forEach(specKeys::add);
        /* Referenced keys are consulted ALWAYS, not only when no declaration matched. Stopping at the
         * first declaration hid a real call site: a record accessor's reference row existed, but a
         * same-named field and private method matched first, so it was never looked for. */
        store.targetKeysByName(spec.searchName()).stream()
                .filter(k -> !Keys.isUnresolved(k) && spec.matchesKey(k) && opts.acceptsKey(k))
                .forEach(specKeys::add);

        var keys = new LinkedHashSet<>(specKeys);
        if (opts.overrides())
            for (var k : specKeys)
                store.declsWithSuper(k).stream().map(Decl::key).filter(Objects::nonNull).forEach(keys::add);

        var unresolved = new LinkedHashSet<String>();
        var spelling = Keys.unresolved(spec.searchName());
        if (!store.refsTo(spelling).isEmpty()) unresolved.add(spelling);
        return new SymbolTarget(decls, List.copyOf(specKeys), List.copyOf(keys), List.copyOf(unresolved));
    }

    public List<Occurrence> occurrences(Store store, Opts opts) {
        var out = new ArrayList<Occurrence>();
        for (var k : keys) store.refsTo(k).stream().filter(o -> opts.accepts(o.kind())).forEach(out::add);
        return out;
    }

    /** Every occurrence regardless of a {@code --kind} filter, so an empty filtered result can say so. */
    public int totalOccurrences(Store store) {
        var n = 0;
        for (var k : keys) n += store.refCount(k);
        return n;
    }

    public List<Occurrence> unresolvedOccurrences(Store store, Opts opts) {
        var out = new ArrayList<Occurrence>();
        for (var k : unresolvedKeys) store.refsTo(k).stream().filter(o -> opts.accepts(o.kind())).forEach(out::add);
        return out;
    }
}
