package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import java.util.Map;
import java.util.Objects;

record PaymentMetricPlan(Binding orders, Binding customers, int status, int testFlag) {
    private static Version pinned(Version parent, int index, Map<String,Version> versions, Kind kind) {
        String key = parent.definition().dependencies().get(index);
        Version v = versions.get(key);
        check(v!=null && v.definition().kind()==kind && Objects.equals(parent.pins().get(key),v.number())
                && v.definition().filter()==null,"Invalid metric dependency");
        return v;
    }

    // 唯一允许的执行模板。依赖顺序由审批版本固定，不解释自由文本或调用者传入的表达式。
    static PaymentMetricPlan compile(Version metric, Map<String,Version> versions) {
        var d = metric.definition();
        check("PAID_CUSTOMERS".equals(d.aggregate()),"Unsupported metric");
        var relation = pinned(metric,0,versions,Kind.RELATION);
        var status = pinned(metric,1,versions,Kind.DIMENSION);
        var flag = pinned(metric,2,versions,Kind.DIMENSION);
        var orders = pinned(relation,0,versions,Kind.ENTITY).definition().binding();
        var customer = pinned(relation,1,versions,Kind.ENTITY);
        var customers = customer.definition().binding();
        check("MANY_TO_ONE".equals(relation.definition().cardinality()) && orders.equals(d.binding()) && !orders.tableId().equals(customers.tableId())
                && customers.fieldId()!=null && "STRING".equals(customer.type()) && "STRING".equals(metric.type())
                && "STRING".equals(status.type()) && "BOOLEAN".equals(flag.type())
                && status.definition().binding().tableId().equals(orders.tableId())
                && !status.definition().binding().fieldId().equals(orders.fieldId())
                && flag.definition().binding().tableId().equals(customers.tableId()),"Invalid relation");
        return new PaymentMetricPlan(orders,customers,status.definition().binding().fieldId(),flag.definition().binding().fieldId());
    }
}
