import Foundation

/// The page element rules of one EasyList-format filter list: plain CSS
/// selectors (`##selector` / `domains##selector`), domain-scoped procedural
/// operators (`:has-text()`, `:upward()`, `:style()`), domain-scoped scriptlets
/// (`##+js(...)`), and the exceptions (`#@#` / `#@?#`) that undo them.
///
/// Mirrored on Android in `CosmeticFilters.kt`; both read the same files.
struct CosmeticFilters: Sendable {
    /// A domain-scoped procedural cosmetic rule (`:has-text()`, `:upward()`, `:style()`).
    struct ProceduralRule: Hashable, Sendable {
        let selector: String
        let hasText: String?
        let upward: String?
        let style: String?
    }

    /// A domain-scoped uBO/AdGuard scriptlet (`##+js(name, arg1, ...)`).
    struct ScriptletRule: Hashable, Sendable {
        let name: String
        let args: [String]
    }

    /// Selectors that apply on every site, in list order.
    let generic: [String]
    /// Selectors from negated-domain rules (`~site.example##.ad`): apply on
    /// every site except the listed domains and their subdomains.
    let genericExcluded: [String: Set<String>]
    /// Selectors listed for certain domains only.
    let byDomain: [String: [String]]
    /// `#@#` exceptions by the domain that names them. An exception covers
    /// that domain and its subdomains: it cancels a generic selector and a
    /// rule inherited from a parent domain alike.
    let exceptions: [String: Set<String>]
    /// Domain-scoped procedural cosmetic rules.
    let proceduralByDomain: [String: [ProceduralRule]]
    /// `#@#` / `#@?#` exceptions for procedural rules, by domain.
    let proceduralExceptions: [String: Set<ProceduralRule>]
    /// Domain-scoped scriptlet rules.
    let scriptletsByDomain: [String: [ScriptletRule]]
    /// `#@#` exceptions for scriptlets, by domain.
    let scriptletExceptions: [String: Set<ScriptletRule>]

    init(
        generic: [String],
        genericExcluded: [String: Set<String>] = [:],
        byDomain: [String: [String]],
        exceptions: [String: Set<String>],
        proceduralByDomain: [String: [ProceduralRule]] = [:],
        proceduralExceptions: [String: Set<ProceduralRule>] = [:],
        scriptletsByDomain: [String: [ScriptletRule]] = [:],
        scriptletExceptions: [String: Set<ScriptletRule>] = [:]
    ) {
        self.generic = generic
        self.genericExcluded = genericExcluded
        self.byDomain = byDomain
        self.exceptions = exceptions
        self.proceduralByDomain = proceduralByDomain
        self.proceduralExceptions = proceduralExceptions
        self.scriptletsByDomain = scriptletsByDomain
        self.scriptletExceptions = scriptletExceptions
    }

    /// Procedural rules that apply to `host` (and its parent domains), minus
    /// any cancelled by a `#@#` / `#@?#` exception on `host` or its parents.
    func proceduralRules(forHost host: String) -> [ProceduralRule] {
        guard !proceduralByDomain.isEmpty else { return [] }
        let hostSuffixes = BlockList.suffixes(of: Self.normalized(host))
        var excepted = Set<ProceduralRule>()
        for domain in hostSuffixes {
            if let rules = proceduralExceptions[domain] { excepted.formUnion(rules) }
        }
        var seen = Set<ProceduralRule>()
        var result: [ProceduralRule] = []
        for domain in hostSuffixes {
            guard let rules = proceduralByDomain[domain] else { continue }
            for rule in rules where !excepted.contains(rule) && seen.insert(rule).inserted { result.append(rule) }
        }
        return result
    }

    /// Scriptlets that apply to `host` (and its parent domains), minus any
    /// cancelled by a `#@#` exception on `host` or its parents.
    func scriptlets(forHost host: String) -> [ScriptletRule] {
        guard !scriptletsByDomain.isEmpty else { return [] }
        let hostSuffixes = BlockList.suffixes(of: Self.normalized(host))
        var excepted = Set<ScriptletRule>()
        for domain in hostSuffixes {
            if let rules = scriptletExceptions[domain] { excepted.formUnion(rules) }
        }
        var seen = Set<ScriptletRule>()
        var result: [ScriptletRule] = []
        for domain in hostSuffixes {
            guard let rules = scriptletsByDomain[domain] else { continue }
            for rule in rules where !excepted.contains(rule) && seen.insert(rule).inserted { result.append(rule) }
        }
        return result
    }

    /// Self-contained document-start JS for procedural rules and scriptlets on `host`,
    /// or `nil` when `host` has neither.
    func runtimeScript(forHost host: String) -> String? {
        let proc = proceduralRules(forHost: host)
        let scr = scriptlets(forHost: host)
        guard !proc.isEmpty || !scr.isEmpty else { return nil }
        return Self.buildRuntimeScript(procedural: proc, scriptlets: scr)
    }

    /// Frame-aware document-start JS covering every domain in this filter set.
    /// Each frame selects only the rules matching its own `location.hostname`
    /// (and parent domains), subtracting exceptions on that frame's host or
    /// its parents.
    func runtimeScript() -> String? {
        guard !proceduralByDomain.isEmpty || !scriptletsByDomain.isEmpty else { return nil }
        let procMap: [String: [[String: String]]] = proceduralByDomain.mapValues { rules in
            rules.map { Self.encodeProcedural($0) }
        }
        let procExcMap: [String: [[String: String]]] = proceduralExceptions.mapValues { rules in
            rules.map { Self.encodeProcedural($0) }
        }
        let scrMap: [String: [[String: Any]]] = scriptletsByDomain.mapValues { rules in
            rules.map { ["n": $0.name, "a": $0.args] }
        }
        let scrExcMap: [String: [[String: Any]]] = scriptletExceptions.mapValues { rules in
            rules.map { ["n": $0.name, "a": $0.args] }
        }
        let payload: [String: Any] = ["p": procMap, "pe": procExcMap, "s": scrMap, "se": scrExcMap]
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys]),
              let json = String(data: data, encoding: .utf8) else { return nil }
        return Self.wrap(engine: Self.runtimeEngineJS, json: json)
    }

    /// `engine` run with `cfg` set to the object `json` describes. The payload
    /// goes in as a string for `JSON.parse`, not as an object literal: a JS
    /// engine reads JSON about twice as fast as the same data as code, and
    /// this script runs in every frame of every page.
    static func wrap(engine: String, json: String) -> String? {
        guard let data = try? JSONSerialization.data(withJSONObject: json, options: [.fragmentsAllowed]),
              let literal = String(data: data, encoding: .utf8) else { return nil }
        return "(function(cfg){" + engine + "})(JSON.parse(" + literal + "));"
    }

    /// The selectors that apply to `host`: the domain-scoped ones for the host
    /// and every parent domain (`sub.a.com` → `sub.a.com`, `a.com`), plus any
    /// negated-domain generic rules that do not exclude `host`, deduplicated,
    /// minus the ones an exception cancels on the host or one of its parents.
    func selectors(forHost host: String) -> [String] {
        let normalized = Self.normalized(host)
        let hostSuffixes = BlockList.suffixes(of: normalized)
        let excepted = exceptedSelectors(for: hostSuffixes)
        var seen = Set<String>()
        var result: [String] = []
        for domain in hostSuffixes {
            guard let selectors = byDomain[domain] else { continue }
            for selector in selectors where !excepted.contains(selector) && seen.insert(selector).inserted {
                result.append(selector)
            }
        }
        if !genericExcluded.isEmpty {
            for selector in genericExcluded.keys.sorted() {
                guard !excepted.contains(selector),
                      let excluded = genericExcluded[selector],
                      !hostSuffixes.contains(where: excluded.contains),
                      seen.insert(selector).inserted else { continue }
                result.append(selector)
            }
        }
        return result
    }

    /// Generic selectors that must be left out on `host` and its subdomains.
    func excludedGeneric(forHost host: String) -> Set<String> {
        let genericSet = Set(generic)
        return exceptedSelectors(for: BlockList.suffixes(of: Self.normalized(host))).intersection(genericSet)
    }

    /// Every exception that covers `host`: from its own domain and its parents.
    private func exceptedSelectors(for hostSuffixes: [String]) -> Set<String> {
        var result = Set<String>()
        for domain in hostSuffixes {
            if let selectors = exceptions[domain] { result.formUnion(selectors) }
        }
        return result
    }

    // MARK: - CSS

    /// The rules as one style sheet: at most 500 selectors per rule. A browser
    /// silently drops a rule that is too long, so the selectors are split.
    static func css(_ selectors: [String]) -> String {
        cssChunks(selectors).joined(separator: "\n")
    }

    /// The style sheet as single rules, each at most 500 selectors: what the
    /// Android script inserts one by one, so a bad selector costs one rule only.
    static func cssChunks(_ selectors: [String]) -> [String] {
        guard !selectors.isEmpty else { return [] }
        var rules: [String] = []
        var start = 0
        while start < selectors.count {
            let end = min(start + 500, selectors.count)
            rules.append(selectors[start..<end].joined(separator: ",\n") + "{display:none!important}")
            start = end
        }
        return rules
    }

    // MARK: - Parsing

    /// Selector text that only a scriptlet or an extended selector engine
    /// understands. A browser would ignore such a rule or, worse, misread it.
    private static let unsupportedTokens = [
        ":has-text", ":-abp-", ":xpath", ":upward", ":remove", ":style",
        ":matches-css", ":matches-path", ":min-text-length", ":watch-attr",
        ":others", ":if",
    ]

    /// The ASCII padding a list may wrap a rule in. A no-break space (U+00A0)
    /// is part of the selector, not padding, so it is kept.
    private static let padding = CharacterSet(charactersIn: " \t\n\u{0C}\r")

    static func parse(_ texts: [String]) -> CosmeticFilters {
        var generic: [String] = []
        var genericSeen = Set<String>()
        var genericExcluded: [String: Set<String>] = [:]
        var byDomain: [String: [String]] = [:]
        var domainSeen: [String: Set<String>] = [:]
        var exceptions: [String: Set<String>] = [:]
        var globalExceptions = Set<String>()
        var proceduralByDomain: [String: [ProceduralRule]] = [:]
        var proceduralSeen: [String: Set<ProceduralRule>] = [:]
        var proceduralExceptions: [String: Set<ProceduralRule>] = [:]
        var scriptletsByDomain: [String: [ScriptletRule]] = [:]
        var scriptletsSeen: [String: Set<ScriptletRule>] = [:]
        var scriptletExceptions: [String: Set<ScriptletRule>] = [:]

        for text in texts {
            text.enumerateLines { raw, _ in
                let line = raw.trimmingCharacters(in: padding)
                guard !line.isEmpty, !line.hasPrefix("!"), !line.hasPrefix("[") else { return }
                guard let hash = line.firstIndex(of: "#") else { return }
                let rest = line[hash...]
                let selectorStart: String.Index
                let exception: Bool
                let extendedMarker: Bool
                if rest.hasPrefix("##") {
                    exception = false
                    extendedMarker = false
                    selectorStart = rest.index(rest.startIndex, offsetBy: 2)
                } else if rest.hasPrefix("#@#") {
                    exception = true
                    extendedMarker = false
                    selectorStart = rest.index(rest.startIndex, offsetBy: 3)
                } else if rest.hasPrefix("#?#") {
                    exception = false
                    extendedMarker = true
                    selectorStart = rest.index(rest.startIndex, offsetBy: 3)
                } else if rest.hasPrefix("#@?#") {
                    exception = true
                    extendedMarker = true
                    selectorStart = rest.index(rest.startIndex, offsetBy: 4)
                } else {
                    return
                }
                let selector = rest[selectorStart...].trimmingCharacters(in: padding)
                guard let parsedDomains = domains(in: line[..<hash]) else { return }

                // Domain-scoped scriptlets: `domain##+js(name, arg1, ...)`
                if !extendedMarker, selector.hasPrefix("+js("), selector.hasSuffix(")") {
                    guard !parsedDomains.included.isEmpty, let scriptlet = parseScriptlet(selector) else { return }
                    if exception {
                        guard parsedDomains.excluded.isEmpty else { return }
                        for domain in parsedDomains.included { scriptletExceptions[domain, default: []].insert(scriptlet) }
                    } else {
                        for domain in parsedDomains.included where scriptletsSeen[domain, default: []].insert(scriptlet).inserted {
                            scriptletsByDomain[domain, default: []].append(scriptlet)
                        }
                        for excluded in parsedDomains.excluded { scriptletExceptions[excluded, default: []].insert(scriptlet) }
                    }
                    return
                }

                // Domain-scoped procedural rules (`:has-text()`, `:upward()`, `:style()`).
                if !parsedDomains.included.isEmpty, let procedural = parseProcedural(selector) {
                    if exception {
                        guard parsedDomains.excluded.isEmpty else { return }
                        for domain in parsedDomains.included { proceduralExceptions[domain, default: []].insert(procedural) }
                    } else {
                        for domain in parsedDomains.included where proceduralSeen[domain, default: []].insert(procedural).inserted {
                            proceduralByDomain[domain, default: []].append(procedural)
                        }
                        for excluded in parsedDomains.excluded { proceduralExceptions[excluded, default: []].insert(procedural) }
                    }
                    return
                }

                if extendedMarker { return }
                guard isSupported(selector) else { return }

                if parsedDomains.included.isEmpty && parsedDomains.excluded.isEmpty {
                    if exception {
                        globalExceptions.insert(selector)
                    } else if genericSeen.insert(selector).inserted {
                        generic.append(selector)
                        genericExcluded.removeValue(forKey: selector)
                    }
                    return
                }

                if exception {
                    guard parsedDomains.excluded.isEmpty else { return }
                    for domain in parsedDomains.included { exceptions[domain, default: []].insert(selector) }
                    return
                }

                if parsedDomains.included.isEmpty {
                    guard !genericSeen.contains(selector) else { return }
                    let excluded = Set(parsedDomains.excluded)
                    if let existing = genericExcluded[selector] {
                        let overlap = existing.intersection(excluded)
                        if overlap.isEmpty {
                            genericExcluded.removeValue(forKey: selector)
                            if genericSeen.insert(selector).inserted { generic.append(selector) }
                        } else {
                            genericExcluded[selector] = overlap
                        }
                    } else {
                        genericExcluded[selector] = excluded
                    }
                    return
                }

                for domain in parsedDomains.included {
                    if domainSeen[domain, default: []].insert(selector).inserted {
                        byDomain[domain, default: []].append(selector)
                    }
                }
                for excluded in parsedDomains.excluded {
                    exceptions[excluded, default: []].insert(selector)
                }
            }
        }

        // An exception without a domain turns the selector off everywhere: in
        // the generic list and in every domain rule alike. The domain
        // exceptions stay keyed by their domain, so a lookup can cancel a rule
        // inherited from a parent domain too.
        var keptByDomain: [String: [String]] = [:]
        for (domain, selectors) in byDomain {
            let own = exceptions[domain] ?? []
            let kept = selectors.filter { !globalExceptions.contains($0) && !own.contains($0) }
            if !kept.isEmpty { keptByDomain[domain] = kept }
        }
        let keptGenericExcluded = genericExcluded.filter { !globalExceptions.contains($0.key) }

        var keptProcedural: [String: [ProceduralRule]] = [:]
        for (domain, rules) in proceduralByDomain {
            let own = proceduralExceptions[domain] ?? []
            let kept = rules.filter { !own.contains($0) }
            if !kept.isEmpty { keptProcedural[domain] = kept }
        }

        var keptScriptlets: [String: [ScriptletRule]] = [:]
        for (domain, rules) in scriptletsByDomain {
            let own = scriptletExceptions[domain] ?? []
            let kept = rules.filter { !own.contains($0) }
            if !kept.isEmpty { keptScriptlets[domain] = kept }
        }

        return CosmeticFilters(
            generic: generic.filter { !globalExceptions.contains($0) },
            genericExcluded: keptGenericExcluded,
            byDomain: keptByDomain,
            exceptions: exceptions,
            proceduralByDomain: keptProcedural,
            proceduralExceptions: proceduralExceptions,
            scriptletsByDomain: keptScriptlets,
            scriptletExceptions: scriptletExceptions
        )
    }

    private static let scriptletAliases: [String: String] = [
        "set-constant": "set-constant", "set": "set-constant",
        "abort-on-property-read": "abort-on-property-read", "aopr": "abort-on-property-read",
        "abort-on-property-write": "abort-on-property-write", "aopw": "abort-on-property-write",
        "abort-current-inline-script": "abort-current-inline-script", "acis": "abort-current-inline-script",
        "no-settimeout-if": "no-settimeout-if", "nostif": "no-settimeout-if",
        "no-setinterval-if": "no-setinterval-if", "nosiif": "no-setinterval-if",
        "remove-attr": "remove-attr", "ra": "remove-attr",
        "remove-class": "remove-class", "rc": "remove-class",
        "json-prune": "json-prune",
        "nobab": "nobab", "bab-defuser": "nobab",
    ]

    private static func parseScriptlet(_ raw: String) -> ScriptletRule? {
        let inner = String(raw.dropFirst(4).dropLast()).trimmingCharacters(in: padding)
        guard !inner.isEmpty else { return nil }
        let parts = inner.split(separator: ",", omittingEmptySubsequences: false)
            .map { $0.trimmingCharacters(in: padding) }
        guard let rawName = parts.first?.lowercased(),
              let canonical = scriptletAliases[rawName] else { return nil }
        return ScriptletRule(name: canonical, args: Array(parts.dropFirst()))
    }

    /// Parses a selector containing `:has-text(...)`, `:upward(...)`, and/or
    /// `:style(...)` into a `ProceduralRule`. Returns `nil` for plain CSS or
    /// unsupported procedural operators.
    private static func parseProcedural(_ selector: String) -> ProceduralRule? {
        guard !selector.hasPrefix("+"), !selector.hasPrefix("^") else { return nil }
        let plain = withoutQuotedValues(selector)
        // Must contain at least one supported procedural operator.
        guard plain.contains(":has-text(") || plain.contains(":upward(") || plain.contains(":style(") else {
            return nil
        }
        // Reject if any other unsupported operator is mixed in.
        for token in [":-abp-", ":xpath", ":remove", ":matches-css", ":matches-path", ":min-text-length", ":watch-attr", ":others", ":if"] {
            if plain.contains(token) { return nil }
        }
        var baseEnd = selector.endIndex
        var hasText: String?
        var upward: String?
        var style: String?
        var cursor = selector.startIndex

        while cursor < selector.endIndex {
            let tail = selector[cursor...]
            let op: String
            if tail.hasPrefix(":has-text(") {
                op = ":has-text("
            } else if tail.hasPrefix(":upward(") {
                op = ":upward("
            } else if tail.hasPrefix(":style(") {
                op = ":style("
            } else {
                cursor = selector.index(after: cursor)
                continue
            }
            if baseEnd == selector.endIndex { baseEnd = cursor }
            let argStart = selector.index(cursor, offsetBy: op.count)
            guard let close = matchingParen(in: selector, from: argStart) else { return nil }
            let arg = String(selector[argStart..<close]).trimmingCharacters(in: padding)
            guard !arg.isEmpty else { return nil }
            switch op {
            case ":has-text(": hasText = arg
            case ":upward(": upward = arg
            case ":style(": style = arg
            default: break
            }
            cursor = selector.index(after: close)
        }

        let base = String(selector[..<baseEnd]).trimmingCharacters(in: padding)
        guard !base.isEmpty, isSupported(base) else { return nil }
        return ProceduralRule(selector: base, hasText: hasText, upward: upward, style: style)
    }

    private static func matchingParen(in text: String, from start: String.Index) -> String.Index? {
        var depth = 1
        var idx = start
        while idx < text.endIndex {
            let ch = text[idx]
            if ch == "(" { depth += 1 }
            else if ch == ")" {
                depth -= 1
                if depth == 0 { return idx }
            }
            idx = text.index(after: idx)
        }
        return nil
    }

    private static func encodeProcedural(_ rule: ProceduralRule) -> [String: String] {
        var dict: [String: String] = ["s": rule.selector]
        if let t = rule.hasText { dict["t"] = t }
        if let u = rule.upward { dict["u"] = u }
        if let st = rule.style { dict["st"] = st }
        return dict
    }

    /// Builds a self-contained document-start JS snippet that executes
    /// `scriptlets` synchronously and applies `procedural` rules via a
    /// throttled `MutationObserver`.
    static func buildRuntimeScript(procedural: [ProceduralRule], scriptlets: [ScriptletRule]) -> String {
        let procArray = procedural.map { encodeProcedural($0) }
        let scrArray: [[String: Any]] = scriptlets.map { ["n": $0.name, "a": $0.args] }
        let payload: [String: Any] = ["p": procArray, "s": scrArray]
        guard let data = try? JSONSerialization.data(withJSONObject: payload),
              let json = String(data: data, encoding: .utf8) else { return "" }
        return wrap(engine: runtimeEngineJS, json: json) ?? ""
    }

    /// Minimal JS runtime for top uBO scriptlets and `:has-text` / `:upward` / `:style`.
    /// Accepts either flat `{p:[...],s:[...]}` or domain-keyed `{p:{host:[...]},s:{host:[...]}}`
    /// and selects rules for the current frame's own `location.hostname`.
    static let runtimeEngineJS = #"""
    try{
    if(window.__taraRuntimeApplied)return;
    Object.defineProperty(window,'__taraRuntimeApplied',{value:true});
    function pickForHost(map,excMap){
      if(!map)return [];
      if(Array.isArray(map))return map;
      var host=(location.hostname||'').toLowerCase().replace(/\.+$/,'');
      if(!host)return [];
      var suffixes=[],rest=host;
      while(rest.indexOf('.')!==-1){
        suffixes.push(rest);
        rest=rest.slice(rest.indexOf('.')+1);
      }
      var excepted={};
      if(excMap){
        for(var e=0;e<suffixes.length;e++){
          var elist=excMap[suffixes[e]];
          if(elist)for(var j=0;j<elist.length;j++)excepted[JSON.stringify(elist[j])]=1;
        }
      }
      var out=[],seen={};
      for(var s=0;s<suffixes.length;s++){
        var list=map[suffixes[s]];
        if(!list)continue;
        for(var i=0;i<list.length;i++){
          var key=JSON.stringify(list[i]);
          if(excepted[key]||seen[key])continue;
          seen[key]=1;
          out.push(list[i]);
        }
      }
      return out;
    }
    var S=pickForHost(cfg.s,cfg.se),P=pickForHost(cfg.p,cfg.pe);
    if(!S.length&&!P.length)return;
    function toVal(v){
      if(v==='true')return true;if(v==='false')return false;if(v==='null')return null;
      if(v==='undefined'||v==='')return undefined;if(v==='noopFunc')return function(){};
      if(v==='trueFunc')return function(){return true};if(v==='falseFunc')return function(){return false};
      if(v==='emptyObj')return {};if(v==='emptyArr')return [];
      if(v==="''"||v==='""')return '';
      var n=Number(v);return isNaN(n)?v:n;
    }
    function setPath(root,path,desc){
      var parts=path.split('.'),cur=root;
      for(var i=0;i<parts.length-1;i++){
        var k=parts[i];if(!cur||typeof cur!=='object')return;
        if(!(k in cur))cur[k]={};cur=cur[k];
      }
      if(cur&&typeof cur==='object')Object.defineProperty(cur,parts[parts.length-1],desc);
    }
    function toRe(s){
      if(!s)return null;
      if(s.length>2&&s[0]==='/'&&s[s.length-1]==='/'){try{return new RegExp(s.slice(1,-1))}catch(e){return null}}
      return s;
    }
    function matchStr(text,needle){
      if(!needle)return true;
      return needle instanceof RegExp?needle.test(text):String(text).indexOf(needle)!==-1;
    }
    function pruneObj(obj,paths){
      if(!obj||typeof obj!=='object')return obj;
      for(var i=0;i<paths.length;i++){
        var parts=paths[i].split('.'),cur=obj;
        for(var j=0;j<parts.length-1&&cur&&typeof cur==='object';j++)cur=cur[parts[j]];
        if(cur&&typeof cur==='object')delete cur[parts[parts.length-1]];
      }
      return obj;
    }
    for(var i=0;i<S.length;i++){
      (function(r){
      var n=r.n,a=r.a||[];
      try{
        if(n==='set-constant'&&a[0]){
          var val=toVal(a[1]||'');
          setPath(window,a[0],{get:function(){return val},set:function(){},configurable:true});
        }else if(n==='abort-on-property-read'&&a[0]){
          var magic='tara_abort_'+Math.random();
          setPath(window,a[0],{get:function(){throw new ReferenceError(magic)},set:function(){},configurable:true});
        }else if(n==='abort-on-property-write'&&a[0]){
          var magicW='tara_abort_'+Math.random();
          setPath(window,a[0],{get:function(){return undefined},set:function(){throw new ReferenceError(magicW)},configurable:true});
        }else if(n==='abort-current-inline-script'&&a[0]){
          var needle=toRe(a[1]);
          setPath(window,a[0],{get:function(){
            var cs=document.currentScript;
            if(cs&&!cs.src&&matchStr(cs.textContent||'',needle))throw new ReferenceError('tara_acis');
            return undefined;
          },set:function(){},configurable:true});
        }else if(n==='no-settimeout-if'||n==='no-setinterval-if'){
          var fnName=n==='no-settimeout-if'?'setTimeout':'setInterval';
          var orig=window[fnName],nd=toRe(a[0]),dl=a[1]?Number(a[1]):null;
          window[fnName]=function(cb,ms){
            var s=typeof cb==='function'?cb.toString():String(cb);
            if(matchStr(s,nd)&&(dl===null||Number(ms)===dl))return 0;
            return orig.apply(this,arguments);
          };
        }else if(n==='json-prune'&&a[0]){
          var paths=a[0].split(/\s+/).filter(Boolean);
          var origParse=JSON.parse;
          JSON.parse=function(){return pruneObj(origParse.apply(this,arguments),paths)};
          if(window.Response&&Response.prototype.json){
            var origJson=Response.prototype.json;
            Response.prototype.json=function(){return origJson.apply(this,arguments).then(function(d){return pruneObj(d,paths)})};
          }
        }else if(n==='nobab'){
          var noop=function(){};
          window.BlockAdBlock=window.FuckAdBlock=function(){this.on=this.onDetected=this.onNotDetected=this.check=this.setOption=noop};
          window.blockAdBlock=window.fuckAdBlock=new window.BlockAdBlock();
        }
      }catch(e){}
      })(S[i]);
    }
    var attrRules=S.filter(function(x){return (x.n==='remove-attr'||x.n==='remove-class')&&x.a&&x.a[0]});
    if(P.length||attrRules.length){
      var compiled=P.map(function(r){return {s:r.s,t:r.t?toRe(r.t):null,u:r.u||null,st:r.st||null}});
      function applyAll(){
        for(var i=0;i<compiled.length;i++){
          var r=compiled[i],els;
          try{els=document.querySelectorAll(r.s)}catch(e){continue}
          for(var j=0;j<els.length;j++){
            var el=els[j];
            if(r.t&&!matchStr(el.textContent||'',r.t))continue;
            var target=el;
            if(r.u){
              var steps=parseInt(r.u,10);
              if(!isNaN(steps)&&String(steps)===r.u){
                for(var k=0;k<steps&&target;k++)target=target.parentElement;
              }else{
                try{target=el.closest(r.u)}catch(e){target=null}
              }
            }
            if(!target)continue;
            if(r.st){target.style.cssText+=';'+r.st}
            else{target.style.setProperty('display','none','important')}
          }
        }
        for(var m=0;m<attrRules.length;m++){
          var ar=attrRules[m],names=ar.a[0].split('|'),sel=ar.a[1]||'*',nodes;
          try{nodes=document.querySelectorAll(sel)}catch(e){continue}
          for(var p=0;p<nodes.length;p++){
            for(var q=0;q<names.length;q++){
              if(ar.n==='remove-attr')nodes[p].removeAttribute(names[q]);
              else nodes[p].classList.remove(names[q]);
            }
          }
        }
      }
      var timer=null;
      function schedule(){if(!timer)timer=setTimeout(function(){timer=null;applyAll()},150)}
      if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',applyAll,{once:true})}
      else{applyAll()}
      new MutationObserver(schedule).observe(document.documentElement||document,{childList:true,subtree:true});
    }
    }catch(e){}
    """#

    /// The domains before `##`, split into positive (`a.com`) and negated
    /// (`~b.com`) lists, lowercased. Both empty means the rule is generic.
    private static func domains(in prefix: Substring) -> (included: [String], excluded: [String])? {
        guard !prefix.isEmpty else { return ([], []) }
        var included: [String] = []
        var excluded: [String] = []
        for rawDomain in prefix.split(separator: ",", omittingEmptySubsequences: false) {
            let trimmed = rawDomain.trimmingCharacters(in: padding).lowercased()
            let negated = trimmed.hasPrefix("~")
            let domain = negated ? String(trimmed.dropFirst()) : trimmed
            guard !domain.isEmpty, domain.allSatisfy(isDomainCharacter) else { return nil }
            if negated { excluded.append(domain) } else { included.append(domain) }
        }
        return (included, excluded)
    }

    private static func isDomainCharacter(_ character: Character) -> Bool {
        character.isASCII
            && (character.isLetter || character.isNumber || character == "." || character == "-" || character == "_")
    }

    /// The selector without the text inside quoted attribute values: the
    /// value names its own content, not a token the browser must understand.
    private static func withoutQuotedValues(_ selector: String) -> String {
        var result = ""
        var quote: Character?
        for character in selector {
            if let open = quote {
                if character == open { quote = nil }
                continue
            }
            if character == "\"" || character == "'" {
                quote = character
                continue
            }
            result.append(character)
        }
        return result
    }

    /// Whether the selector is plain CSS a content blocker can inject.
    private static func isSupported(_ selector: String) -> Bool {
        guard !selector.isEmpty else { return false }
        // `##+js(...)` is a scriptlet and `##^script` an HTML filter; the
        // marker after `##` is all that is left once the prefix is out of the
        // way.
        if selector.hasPrefix("+") || selector.hasPrefix("^") { return false }
        // Text inside a quoted attribute value names its value, not a token:
        // `[data-placement="rail:style"]` is plain CSS.
        let plain = withoutQuotedValues(selector)
        for token in unsupportedTokens where plain.contains(token) { return false }
        // A combinator or a comma at either end addresses no element, and two
        // in a row (`.a > > .b`) is malformed too: a browser drops the whole
        // rule such a selector sits in.
        // CSS whitespace only: a no-break space belongs to the selector.
        let trimmed = plain.trimmingCharacters(in: padding)
        guard let first = trimmed.first, let last = trimmed.last,
              !isSeparator(first), !isSeparator(last) else { return false }
        var previous: Character?
        for character in plain {
            if isPadding(character) { continue }
            if isSeparator(character), let previous, isSeparator(previous) { return false }
            previous = character
        }

        var brackets = 0
        var parentheses = 0
        var quote: Character?
        for character in selector {
            if let open = quote {
                if character == open { quote = nil }
                continue
            }
            switch character {
            case "\"", "'":
                quote = character
            case "[": brackets += 1
            case "]":
                brackets -= 1
                if brackets < 0 { return false }
            case "(": parentheses += 1
            case ")":
                parentheses -= 1
                if parentheses < 0 { return false }
            case "{", "}", "\\":
                return false
            default:
                break
            }
        }
        return quote == nil && brackets == 0 && parentheses == 0
    }

    /// One of the five characters CSS counts as whitespace.
    private static func isPadding(_ character: Character) -> Bool {
        character == " " || character == "\t" || character == "\n" || character == "\u{0C}" || character == "\r"
    }

    /// A combinator or a comma: it belongs between two selectors.
    private static func isSeparator(_ character: Character) -> Bool {
        character == ">" || character == "+" || character == "~" || character == ","
    }

    private static func normalized(_ host: String) -> String {
        var value = host.lowercased()
        while value.hasSuffix(".") { value.removeLast() }
        return value
    }

    // MARK: - WebKit rules

    /// The selectors as a WebKit content rule list.
    ///
    /// A generic selector some site excepts gets a rule of its own with
    /// `unless-domain`, and plain ones are chunked. A domain gets its own
    /// `if-domain` rules. A selector a site below that domain excepts cannot
    /// be taken out of the `if-domain` rule, and WebKit forbids putting
    /// `if-domain` and `unless-domain` in one trigger: it is left out of the
    /// parent rule and re-emitted with a `url-filter` for the parent domain
    /// and `unless-domain` for the excepting sites, which is the same set of
    /// pages without the excepted ones.
    func contentRuleListJSON() -> String {
        // Selector → the domains that except it.
        var exceptedBy: [String: Set<String>] = [:]
        for (domain, selectors) in exceptions {
            for selector in selectors { exceptedBy[selector, default: []].insert(domain) }
        }

        var rules: [[String: Any]] = []

        var plainGeneric: [String] = []
        for selector in generic {
            guard let domains = exceptedBy[selector], !domains.isEmpty else {
                plainGeneric.append(selector)
                continue
            }
            rules.append(Self.rule(selectors: [selector], unlessDomains: domains.sorted().map { Self.prefix($0) }))
        }
        rules.insert(contentsOf: Self.chunks(of: plainGeneric).map { Self.rule(selectors: $0) }, at: 0)

        for selector in genericExcluded.keys.sorted() {
            let excluded = (genericExcluded[selector] ?? []).union(exceptedBy[selector] ?? [])
            rules.append(Self.rule(selectors: [selector], unlessDomains: excluded.sorted().map { Self.prefix($0) }))
        }

        for domain in byDomain.keys.sorted() {
            var plainDomain: [String] = []
            // Selectors excepted below this domain, grouped by the excepting
            // sites: one rule stays off several subdomains at once.
            var exceptedHere: [String: [String]] = [:]
            for selector in byDomain[domain] ?? [] {
                let domains = exceptedBy[selector] ?? []
                // An exception at this domain or a parent cancels it for good.
                if domains.contains(where: { domain == $0 || domain.hasSuffix("." + $0) }) { continue }
                let below = domains.filter { $0.hasSuffix("." + domain) }
                guard !below.isEmpty else {
                    plainDomain.append(selector)
                    continue
                }
                exceptedHere[below.sorted().joined(separator: ","), default: []].append(selector)
            }
            rules.append(contentsOf: Self.chunks(of: plainDomain).map {
                Self.rule(selectors: $0, ifDomains: [Self.prefix(domain)])
            })
            for key in exceptedHere.keys.sorted() {
                let domains = key.split(separator: ",").map { "*\($0)" }
                rules.append(contentsOf: Self.chunks(of: exceptedHere[key] ?? []).map {
                    Self.rule(
                        selectors: $0,
                        unlessDomains: domains,
                        // Only the page itself: an image from the domain on an
                        // unrelated page must not bring the rule along.
                        resourceTypes: ["document"],
                        urlFilter: Self.documentFilter(domain)
                    )
                })
            }
        }

        guard let data = try? JSONSerialization.data(withJSONObject: rules),
              let json = String(data: data, encoding: .utf8) else { return "[]" }
        return json
    }

    /// A WebKit domain list entry: the domain and its subdomains.
    private static func prefix(_ domain: String) -> String { "*\(domain)" }

    /// A regex for a document on `domain` or one of its subdomains. JSON
    /// escaping is done by the encoder, so the string carries one backslash
    /// per escape. The optional dot before the port or path delimiter allows
    /// a root-qualified host (`example.com.`), which is the same site.
    private static func documentFilter(_ domain: String) -> String {
        "^[^:]+://+([^:/]+\\.)?" + domain.replacingOccurrences(of: ".", with: "\\.") + "\\.?[:/]"
    }

    /// At most 250 selectors per rule: WebKit stops reading longer ones.
    private static func chunks(of selectors: [String]) -> [[String]] {
        var result: [[String]] = []
        var start = 0
        while start < selectors.count {
            let end = min(start + 250, selectors.count)
            result.append(Array(selectors[start..<end]))
            start = end
        }
        return result
    }

    private static func rule(
        selectors: [String],
        ifDomains: [String]? = nil,
        unlessDomains: [String]? = nil,
        resourceTypes: [String]? = nil,
        urlFilter: String = ".*"
    ) -> [String: Any] {
        var trigger: [String: Any] = ["url-filter": urlFilter]
        if let ifDomains { trigger["if-domain"] = ifDomains }
        if let unlessDomains { trigger["unless-domain"] = unlessDomains }
        if let resourceTypes { trigger["resource-type"] = resourceTypes }
        return [
            "trigger": trigger,
            "action": ["type": "css-display-none", "selector": selectors.joined(separator: ",\n")],
        ]
    }
}
