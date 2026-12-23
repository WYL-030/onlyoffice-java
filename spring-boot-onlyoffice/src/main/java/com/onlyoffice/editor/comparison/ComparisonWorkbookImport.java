package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.ComparisonChangeTarget;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 预览并确认回传，事务中只修改当前账号的核对和备注。@author WangYunL */
@Service
final class ComparisonWorkbookImport {
    private static final String ID = "id";
    private static final String READY = "ready";
    private static final String INVALID = "invalid";
    private static final String SAME = "same";
    private static final String PARAGRAPH_BREAK = "\n\n";
    private static final int HASH_LENGTH = 64;
    private final ComparisonWorkbookRead reader;
    private final MarkedComparisonPreviews marked;
    private final ComparisonChangeTarget targets;
    private final ComparisonReviewService reviewKeys;
    private final ComparisonReviewStore reviews;
    private final ComparisonReviewNoteStore notes;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;

    ComparisonWorkbookImport(ComparisonWorkbookRead reader, MarkedComparisonPreviews marked, ComparisonChangeTarget targets,
                             ComparisonReviewService reviewKeys, ComparisonReviewStore reviews, ComparisonReviewNoteStore notes,
                             ObjectMapper json, PlatformTransactionManager manager) {
        this.reader = reader;
        this.marked = marked;
        this.targets = targets;
        this.reviewKeys = reviewKeys;
        this.reviews = reviews;
        this.notes = notes;
        this.json = json;
        this.transactions = new TransactionTemplate(manager);
    }

    List<Map<String, Object>> preview(EditorSessions.PreviewPair source, MultipartFile file) throws IOException {
        List<ComparisonWorkbookRead.ReviewRow> rows = reader.read(file);
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        List<Pending> changes = prepare(source, copies, rows);
        List<Map<String, Object>> result = new ArrayList<>(changes.size());
        for (Pending change : changes) {
            result.add(change.view());
        }
        return result;
    }

    /** 重新验证全部所选项，若任何一项出现冲突则整批回滚。@author WangYunL */
    Map<String, Integer> apply(EditorSessions.PreviewPair source, JsonNode request) throws IOException {
        Map<String, String> guards = new HashMap<>(16);
        List<ComparisonWorkbookRead.ReviewRow> rows = submitted(request.path("items"), guards);
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        String user = userKey();
        return transactions.execute(status -> {
            List<Pending> changes;
            try {
                changes = prepare(source, copies, rows);
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "比较快照已不可用，请重新比较后导入", failure);
            }
            int applied = 0;
            // 按差异原序号写入，多个导入请求争用时保持相同的锁顺序。@author WangYunL
            changes.sort(java.util.Comparator.comparingInt(item -> item.row.ordinal));
            for (Pending item : changes) {
                if (SAME.equals(item.status)) {
                    continue;
                }
                if (!READY.equals(item.status) || !item.guard.equals(guards.get(item.row.id))) {
                    throw conflict();
                }
                save(user, item);
                applied++;
            }
            Map<String, Integer> counts = new LinkedHashMap<>(4);
            counts.put("applied", applied);
            counts.put("unchanged", changes.size() - applied);
            return counts;
        });
    }

    private void save(String user, Pending item) {
        if (!item.oldNote.equals(item.newNote)) {
            ComparisonReviewNoteStore.Note replacement = new ComparisonReviewNoteStore.Note(item.newNote, UUID.randomUUID().toString());
            if (!notes.save(user, item.pair, item.row.id, item.noteVersion, replacement)) {
                throw conflict();
            }
        }
        if (item.reviewed != item.nextReviewed) {
            reviews.set(user, item.pair, item.row.id, item.nextReviewed);
        }
    }

    private List<Pending> prepare(EditorSessions.PreviewPair source, EditorSessions.MarkedPair copies, List<ComparisonWorkbookRead.ReviewRow> rows)
        throws IOException {
        List<Map<String, String>> manifest = copies.manifest.getChanges();
        Set<String> seen = new HashSet<>(rows.size());
        Set<String> repeated = new HashSet<>(16);
        for (ComparisonWorkbookRead.ReviewRow row : rows) {
            if (!seen.add(row.id)) {
                repeated.add(row.id);
            }
        }
        String user = userKey();
        Map<String, PreviousGroup> groups = new HashMap<>(16);
        List<Pending> result = new ArrayList<>(rows.size());
        for (ComparisonWorkbookRead.ReviewRow row : rows) {
            Pending item = new Pending(row);
            result.add(item);
            String error = invalidReason(row, repeated.contains(row.id), manifest.size());
            if (error != null) {
                item.error = error;
                continue;
            }
            Map<String, String> change = manifest.get(row.ordinal - 1);
            if (!row.id.equals(change.get(ID)) || !row.fingerprint.equals(targets.fingerprint(source, copies, change))) {
                item.error = "差异与当前比较版本不一致，请使用对应版本的核对表";
                continue;
            }
            item.label = change.get("label");
            String group = ComparisonReviewService.group(change);
            PreviousGroup previous = groups.get(group);
            if (previous == null) {
                String pair = reviewKeys.key(source, copies, group);
                previous = new PreviousGroup(pair, new HashSet<>(reviews.list(user, pair)), notes.list(user, pair));
                groups.put(group, previous);
            }
            calculate(user, previous, item);
        }
        return result;
    }

    /** 已确认标为已核对，需跟进或待补充转为未核对，只有意见时保持现状。@author WangYunL */
    private void calculate(String user, PreviousGroup group, Pending item) throws IOException {
        ComparisonWorkbookRead.ReviewRow row = item.row;
        item.pair = group.pair;
        item.reviewed = group.reviewed.contains(row.id);
        item.nextReviewed = row.decision.isEmpty() ? item.reviewed : ComparisonWorkbookFormat.CONFIRMED.equals(row.decision);
        ComparisonReviewNoteStore.Note note = group.notes.get(row.id);
        item.oldNote = note == null ? "" : note.text;
        item.noteVersion = note == null ? "" : note.version;
        String addition = "离线核对" + (row.decision.isEmpty() ? "" : " · " + row.decision) + (row.opinion.isEmpty() ? "" : "\n" + row.opinion);
        item.newNote = append(item.oldNote, addition);
        if (item.newNote.length() > ComparisonWorkbookFormat.MAX_NOTES) {
            item.error = "与已有备注合并后超过 1000 个字符，请缩短离线意见";
            return;
        }
        boolean changed = item.reviewed != item.nextReviewed || !item.oldNote.equals(item.newNote);
        item.status = changed ? READY : SAME;
        item.guard = DocumentDigest.sha256(json.writeValueAsString(Arrays.asList(user, row.id, row.fingerprint,
            item.noteVersion, item.reviewed, row.decision, row.opinion)));
    }

    private static String append(String existing, String addition) {
        if (existing.isEmpty()) {
            return addition;
        }
        String framed = PARAGRAPH_BREAK + existing + PARAGRAPH_BREAK;
        return framed.contains(PARAGRAPH_BREAK + addition + PARAGRAPH_BREAK) ? existing : existing + PARAGRAPH_BREAK + addition;
    }

    private static String invalidReason(ComparisonWorkbookRead.ReviewRow row, boolean duplicate, int size) {
        if (row.error != null) {
            return row.error;
        }
        if (duplicate) {
            return "核对表中同一差异重复出现";
        }
        if (row.ordinal < 1 || row.ordinal > size || row.id.isEmpty() || row.fingerprint.length() != HASH_LENGTH) {
            return "该行的差异编号或版本依据无效";
        }
        if (!ComparisonWorkbookFormat.validDecision(row.decision)) {
            return "请选择已确认、需跟进或待补充";
        }
        if (row.decision.isEmpty() && row.opinion.isEmpty()) {
            return "没有填写结论或意见";
        }
        return row.opinion.length() > ComparisonWorkbookFormat.MAX_NOTES ? "离线意见最多 1000 个字符" : null;
    }

    private static List<ComparisonWorkbookRead.ReviewRow> submitted(JsonNode values, Map<String, String> guards) {
        if (!values.isArray() || values.isEmpty() || values.size() > ComparisonWorkbookFormat.MAX_ROWS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要导入的差异");
        }
        List<ComparisonWorkbookRead.ReviewRow> rows = new ArrayList<>(values.size());
        for (JsonNode node : values) {
            String id = readString(node, "id", 80);
            String guard = readString(node, "guard", HASH_LENGTH);
            if (guard.length() != HASH_LENGTH || guards.put(id, guard) != null) {
                throw conflict();
            }
            rows.add(new ComparisonWorkbookRead.ReviewRow(0, node.path("ordinal").asInt(), id,
                readString(node, "fingerprint", HASH_LENGTH), readString(node, "decision", 16),
                readString(node, "opinion", ComparisonWorkbookFormat.MAX_NOTES)));
        }
        return rows;
    }

    private static String readString(JsonNode node, String field, int limit) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.textValue().length() > limit) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "导入字段无效，请重新预览核对表");
        }
        return value.textValue();
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "部分差异、核对状态或备注已变化，请重新预览后再导入");
    }

    private static String userKey() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    /** 同一指纹组只读取一次个人状态与备注。@author WangYunL */
    private static final class PreviousGroup {
        final String pair;
        final Set<String> reviewed;
        final Map<String, ComparisonReviewNoteStore.Note> notes;

        PreviousGroup(String pair, Set<String> reviewed, Map<String, ComparisonReviewNoteStore.Note> notes) {
            this.pair = pair;
            this.reviewed = reviewed;
            this.notes = notes;
        }
    }

    /** 回传前展示当前行的实际操作和最近核对版本。@author WangYunL */
    private static final class Pending {
        final ComparisonWorkbookRead.ReviewRow row;
        String status = INVALID;
        String label;
        String error;
        String pair;
        String oldNote;
        String newNote;
        String noteVersion;
        String guard;
        boolean reviewed;
        boolean nextReviewed;

        Pending(ComparisonWorkbookRead.ReviewRow row) {
            this.row = row;
        }

        Map<String, Object> view() {
            Map<String, Object> result = new LinkedHashMap<>(16);
            result.put("line", row.line);
            result.put("ordinal", row.ordinal);
            result.put("status", status);
            result.put("label", label);
            result.put("error", error);
            result.put("id", row.id);
            result.put("fingerprint", row.fingerprint);
            result.put("decision", row.decision);
            result.put("opinion", row.opinion.substring(0, Math.min(row.opinion.length(), ComparisonWorkbookFormat.MAX_NOTES)));
            result.put("guard", guard);
            result.put("reviewed", reviewed);
            result.put("nextReviewed", nextReviewed);
            result.put("addNote", !Objects.equals(oldNote, newNote));
            return result;
        }
    }
}
