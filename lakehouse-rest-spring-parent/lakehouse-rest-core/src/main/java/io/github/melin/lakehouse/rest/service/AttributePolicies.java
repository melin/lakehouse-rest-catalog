// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.PolicyExpressions;
import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 仅从服务端配置绑定。表 ID 随重命名保留，同名重建不继承。 */
@Component
@ConfigurationProperties(prefix = "lakehouse.rest.abac", ignoreUnknownFields = false)
public class AttributePolicies {
    public enum Mode { SHADOW, ENFORCE }
    public record Rule(String tableId, Mode mode, String attribute, String requiredValue,
                       String rowColumn, List<String> hidden, Map<String, Integer> fieldIds) {
        public Rule {
            Objects.requireNonNull(mode);
            fieldIds = fieldIds == null ? Map.of() : Map.copyOf(fieldIds);
            hidden = hidden == null ? List.of() : List.copyOf(hidden);
            if (List.of(tableId, attribute, requiredValue).stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Missing asset or attribute");
            }
        }
    }

    public record Decision(boolean denied, int matched, Map<String, Object> row, List<String> hidden) {
        void check() {
            if (denied) throw ApiException.forbidden("Attribute policy denied this request");
        }
        Map<String, Object> intersect(Map<String, Object> existing) {
            return and(existing, row);
        }
    }

    private List<Rule> rules = List.of();
    private Map<String, Map<String, String>> subjects = Map.of();

    public void setRules(List<Rule> rules) { this.rules = List.copyOf(rules); }
    public void setSubjects(Map<String, Map<String, String>> subjects) {
        var frozen = new HashMap<String, Map<String, String>>();
        subjects.forEach((name, attrs) -> frozen.put(name, Map.copyOf(attrs)));
        this.subjects = Map.copyOf(frozen);
    }
    List<Rule> enforced() { return rules.stream().filter(r -> r.mode() == Mode.ENFORCE).toList(); }
    boolean protects(String id) { return enforced().stream().anyMatch(r -> r.tableId().equals(id)); }

    private static Map<String, Object> and(Map<String, Object> a, Map<String, Object> b) {
        if (a == null) return b;
        return b == null ? a : Map.of("op", "and", "left", a, "right", b);
    }

    Decision decide(String id, String principal, GovernanceSchemaService.Snapshot snapshot, boolean shadow) {
        var schema = snapshot.view();
        var attrs = subjects.getOrDefault(principal, Map.of());
        Map<String, Object> row = null;
        var hidden = new LinkedHashSet<String>();
        int matches = 0;
        for (Rule rule : rules) {
            if (!rule.tableId().equals(id) || (!shadow && rule.mode() == Mode.SHADOW)) continue;
            String value = attrs.get(rule.attribute());
            var refs = new LinkedHashSet<>(rule.hidden());
            if (rule.rowColumn() != null) refs.add(rule.rowColumn());
            for (String name : refs) {
                var field = snapshot.columns().get(name);
                // 仅按名称执行会在同名重建时误授权。缺配置时保留取票保护，并拒绝访问。
                if (field == null || field.id() == null || !field.id().equals(rule.fieldIds().get(name))) {
                    return new Decision(true, matches, null, List.of());
                }
            }
            if (!rule.requiredValue().equals(value) || !schema.columns().containsAll(rule.hidden())
                    || (rule.rowColumn() != null
                    && !PolicyExpressions.STRING.equals(schema.types().get(rule.rowColumn())))) {
                return new Decision(true, matches, null, List.of());
            }
            if (rule.rowColumn() != null) {
                var expr = Map.of("op", "eq", "left", Map.of("col", rule.rowColumn()), "right", Map.of("lit", value));
                row = and(row, PolicyExpressions.parseRowFilter(expr, schema).ast());
            }
            hidden.addAll(rule.hidden());
            matches++;
        }
        return new Decision(false, matches, row, List.copyOf(hidden));
    }
}
