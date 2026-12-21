package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import io.github.melin.lakehouse.rest.domain.entity.BusinessSourceEntity;
import io.github.melin.lakehouse.rest.domain.repo.BusinessSourceRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A source holds the last complete generation and immutable promotion references. */
@Service
@RequiredArgsConstructor
public class BusinessKnowledgeService {
    private final BusinessSemanticService business;
    private final BusinessSourceRepository sources;

    private final BusinessSourceAudit audit;
    private final java.time.Clock clock;

    public enum Operation { READ_TEXT, SAMPLE, DRILL, EXPORT }
    public record Permit(long expires, Set<Operation> actions) {}
    public record Status(long generation, Long lastSuccess, List<BusinessSourceAudit.Event> events) {}
    public record Inspection(long generation, int count, List<Fragment> rows) {}
    public record Sync(long expected, Binding table, String markdown, Set<String> readers,
                       Map<String,Permit> initialPermits) {
        public Sync(long expected, Binding table, String markdown, Set<String> readers) {
            this(expected,table,markdown,readers,Map.of());
        }
    }
    public record Fragment(int line, String digest, String text) {}
    public record Evidence(String reference, String source, long generation, int line, String digest,
                           String actor, String key, int number) {}
    public record Reference(Evidence evidence, boolean needsReview) {}
    public record View(long generation, List<Fragment> fragments, List<Reference> references) {}
    public record Promote(long revision, long generation, int line, String digest, String key, String name) {}
    record Data(Binding table, Set<String> readers, long generation,
                List<Fragment> fragments, List<Evidence> evidence, Long success, Map<String, Permit> permits) {
        Data {
            permits = permits == null ? Map.of() : Map.copyOf(permits);
        }
    }

    private static String storageId(String domain, String source) {
        check(source.matches("[a-z][a-z0-9_-]{0,63}"), "Invalid source");
        return domain + "/" + source;
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Fragment> split(String text) {
        check(text != null && text.getBytes(StandardCharsets.UTF_8).length <= 60000, "Invalid source size");
        var lines = text.lines().toList();
        var fragments = new ArrayList<Fragment>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i).strip();
            if (line.isEmpty()) continue;
            check(line.length() <= 4096, "Line too long");
            fragments.add(new Fragment(i + 1, digest(line), line));
        }
        return fragments;
    }

    private void save(String id, Data data) {
        String document = Json.write(data);
        check(document.getBytes(StandardCharsets.UTF_8).length <= 60000, "Source capacity exceeded");
        var entity = new BusinessSourceEntity();
        entity.setId(id);
        entity.setDocument(document);
        sources.save(entity);
    }

    @Transactional
    public long sync(String domain, String source, Sync request) {
        business.sourceAccess(domain, Right.MANAGE, true);
        String id = storageId(domain, source);
        try {
            long generation = replace(id,request);
            audit.record(id,"SYNC",generation);
            return generation;
        } catch (RuntimeException failure) {
            String code = failure instanceof ApiException e ? switch (e.getStatus()) {
                case 403 -> "SYNC_DENIED";
                case 409 -> "SYNC_CONFLICT";
                case 400 -> "SYNC_INVALID";
                default -> "SYNC_FAILED";
            } : "SYNC_FAILED";
            audit.failed(id,code);
            throw failure;
        }
    }

    private long replace(String id, Sync request) {
        var old = sources.findById(id).map(row -> Json.read(row.getDocument(), Data.class)).orElse(null);
        if ((old == null ? 0 : old.generation()) != request.expected()) throw ApiException.conflict("Stale generation");
        check(old == null || Objects.equals(request.table(), old.table()), "Cannot rebind a source");
        check((request.table() == null) != (request.markdown() == null), "Supply one source");
        check(request.readers() != null && request.readers().stream().allMatch(r -> r != null && !r.isBlank()), "Explicit readers required");
        var fragments = split(request.table() == null ? request.markdown() : business.tableDescription(request.table()));
        boolean same = old != null && old.fragments().equals(fragments) && old.readers().equals(request.readers());
        long next = same ? old.generation() : request.expected() + 1;
        var permits = new HashMap<String, Permit>();
        if (old != null) {
            permits.putAll(old.permits());
            permits.keySet().retainAll(request.readers());
        }
        // 首次添加受限读者和限制原文权限在同一事务生效，重试不能覆盖管理员后来的撤权。
        if (request.initialPermits() != null) {
            request.initialPermits().forEach((reader,permit) -> {
                check(request.readers().contains(reader) && permit != null && permit.actions() != null,
                        "Invalid initial permit");
                if (old == null || !old.readers().contains(reader)) permits.put(reader,permit);
            });
        }
        save(id, new Data(request.table(), request.readers(), next, fragments,
                old == null ? List.of() : old.evidence(),clock.millis(),permits));
        return next;
    }

    @Transactional
    public void permit(String domain, String source, String reader, Permit permit) {
        business.sourceAccess(domain,Right.MANAGE,true);
        var id = storageId(domain,source);
        var d = sources.findById(id).map(e -> Json.read(e.getDocument(),Data.class))
                .orElseThrow(() -> ApiException.forbidden("Source unavailable"));
        check(d.readers().contains(reader) && permit.actions() != null,"Reader required");
        var acl = new HashMap<>(d.permits());
        acl.put(reader,permit);
        save(id,new Data(d.table(),d.readers(),d.generation(),d.fragments(),d.evidence(),d.success(),acl));
        audit.record(id,"PERMIT",d.generation());
    }

    @Transactional(readOnly=true)
    public Status status(String domain, String source) {
        business.sourceAccess(domain,Right.MANAGE,false);
        String id = storageId(domain,source);
        var d = sources.findById(id).map(e -> Json.read(e.getDocument(),Data.class)).orElse(null);
        return new Status(d == null ? 0 : d.generation(), d == null ? null : d.success(),audit.recent(id));
    }

    @Transactional
    public Inspection inspect(String domain, String source, Operation op) {
        business.sourceAccess(domain,Right.READ,false);
        String id = storageId(domain,source);
        var data = readable(id);
        var permit = data.permits().get(user());
        if (permit == null || !permit.actions().contains(op)) {
            audit.failed(id,"DENIED_" + op);
            throw ApiException.forbidden("Operation unavailable");
        }
        audit.record(id,op.name(),data.generation());
        return new Inspection(data.generation(),data.fragments().size(),switch (op) {
            case SAMPLE -> data.fragments().stream().limit(3).toList();
            case DRILL -> List.of();
            case EXPORT, READ_TEXT -> data.fragments();
        });
    }

    private Data readable(String id) {
        try {
            return authorized(id);
        } catch (RuntimeException failure) {
            audit.failed(id,"READ_DENIED");
            throw failure;
        }
    }

    private Data authorized(String id) {
        var data = sources.findById(id).map(row -> Json.read(row.getDocument(), Data.class))
                .filter(d -> d.readers().contains(user())).orElseThrow(() -> ApiException.forbidden("Source unavailable"));
        var permit = data.permits().get(user());
        if (permit != null && permit.expires() <= clock.millis()) throw ApiException.forbidden("Grant expired");
        if (data.table() != null) business.tableDescription(data.table());
        return data;
    }

    @Transactional
    public View read(String domain, String source) {
        business.sourceAccess(domain, Right.READ, false);
        var data = readable(storageId(domain, source));
        requireText(data);
        var refs = data.evidence().stream().map(e -> new Reference(e, data.fragments().stream()
                .noneMatch(f -> f.line() == e.line() && f.digest().equals(e.digest())))).toList();
        audit.record(storageId(domain, source),"READ",data.generation());
        return new View(data.generation(), data.fragments(), refs);
    }

    private static void requireText(Data data) {
        var permit = data.permits().get(user());
        if (permit != null && !permit.actions().contains(Operation.READ_TEXT)) {
            throw ApiException.forbidden("Source text unavailable");
        }
    }

    @Transactional
    public Evidence promote(String domain, String source, Promote request) {
        business.sourceAccess(domain, Right.CONTRIBUTE, true);
        String id = storageId(domain, source);
        var data = readable(id);
        requireText(data);
        if (data.generation() != request.generation()) throw ApiException.conflict("Stale generation");
        check(data.fragments().stream().anyMatch(f -> f.line() == request.line() && f.digest().equals(request.digest())),
                "Fragment unavailable");
        for (var ref : data.evidence()) {
            if (ref.line() == request.line() && ref.digest().equals(request.digest()) && ref.key().equals(request.key())) {
                return ref;
            }
        }
        // Never copy restricted source text into the domain. Only the supplied public label is shared.
        var definition = new Definition(Kind.TERM, request.name(), List.of(), null, data.table(), null, null,
                null, null, List.of(), null, null, "knowledge:" + UUID.randomUUID(), null, null);
        business.change(domain, new Command(request.revision(), Action.SAVE, request.key(), 1,
                definition, null, null, null));
        var evidence = new Evidence(definition.evidence(), source, data.generation(), request.line(), request.digest(), user(), request.key(), 1);
        var refs = new ArrayList<>(data.evidence());
        refs.add(evidence);
        save(id, new Data(data.table(), data.readers(), data.generation(), data.fragments(), refs,data.success(),data.permits()));
        return evidence;
    }
}
