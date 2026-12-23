package com.onlyoffice.editor.form;

import com.onlyoffice.editor.EditorSessions;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.io.StringReader;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 以账号与模板标识隔离草稿，更新和清理均由数据库原子核对轮次。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@Repository
public class PdfFormDraftStore {
    private static final String MATCH_SOURCE = " WHERE user_key = ? AND source_id = ?";
    private static final String LIST = "SELECT source_id, updated_at FROM oo_pdf_form_draft"
        + " WHERE user_key = ? ORDER BY updated_at DESC, source_id";
    private static final String FIND = "SELECT revision, updated_at, source_digest, field_json FROM oo_pdf_form_draft" + MATCH_SOURCE;
    private static final String INSERT = "INSERT INTO oo_pdf_form_draft"
        + " (revision, updated_at, field_json, user_key, source_id, source_digest) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String UPDATE = "UPDATE oo_pdf_form_draft SET revision = ?, updated_at = ?, field_json = ?"
        + MATCH_SOURCE + " AND source_digest = ? AND revision = ?";
    private static final String REMOVE = "DELETE FROM oo_pdf_form_draft" + MATCH_SOURCE + " AND revision = ?";
    private static final String CONSUME = REMOVE + " AND source_digest = ?";
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{32}");
    private final JdbcTemplate jdbc;

    /**
     * 绑定工作台数据源，使草稿与正式提交共用事务。
     *
     * @param jdbc 工作台数据库访问模板
     * @author WangYunL
     * @since 2026-12-19
     */
    PdfFormDraftStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 只读取来源标识及更新时间。
     *
     * @param owner 当前登录账号摘要
     * @return 按最后保存时间降序排列的个人草稿摘要
     * @author WangYunL
     * @since 2026-12-19
     */
    List<Summary> list(String owner) {
        return access(() -> jdbc.query(LIST, (row, index) -> new Summary(row.getString(1), row.getLong(2)), owner));
    }

    /**
     * 读取指定来源的个人草稿，仅在会话快照一致时读取字段正文。
     *
     * @param owner 当前登录账号摘要
     * @param source 文件库源文件标识
     * @param digest 填写会话快照的内容摘要
     * @return 草稿记录，尚未保存时返回 null
     * @author WangYunL
     * @since 2026-12-19
     */
    Row find(String owner, String source, String digest) {
        return access(() -> jdbc.query(FIND, result -> {
            if (!result.next()) {
                return null;
            }
            String values = digest.equals(result.getString(3)) ? result.getString(4) : null;
            return new Row(result.getString(1), result.getLong(2), values);
        }, owner, source));
    }

    /**
     * 首次写入依靠唯一键排除并发创建，更新时核对已有轮次和模板摘要。
     *
     * @param owner 当前登录账号摘要
     * @param source 源文件标识
     * @param digest 填写会话快照的内容摘要
     * @param expected 已读取的轮次，首次写入传空字符串
     * @param values 已校验的填写值 JSON
     * @return 成功保存的新轮次及保存内容
     * @author WangYunL
     * @since 2026-12-19
     */
    Row save(String owner, String source, String digest, String expected, String values) {
        boolean create = expected.isEmpty();
        if (!create) {
            requireRevision(expected);
        }
        Row next = new Row(EditorSessions.newKey(), System.currentTimeMillis(), values);
        try (StringReader fields = new StringReader(values)) {
            int changed = access(() -> jdbc.update(connection -> {
                PreparedStatement statement = connection.prepareStatement(create ? INSERT : UPDATE);
                statement.setString(1, next.revision);
                statement.setLong(2, next.updatedAt);
                statement.setCharacterStream(3, fields, values.length());
                statement.setString(4, owner);
                statement.setString(5, source);
                statement.setString(6, digest);
                if (!create) {
                    statement.setString(7, expected);
                }
                return statement;
            }));
            if (changed != 1) {
                throw conflict();
            }
        }
        return next;
    }

    /**
     * 删除本人指定轮次的草稿。随提交清理时必须同时匹配会话快照。
     *
     * @param owner 当前登录账号摘要
     * @param source 源文件标识
     * @param revision 用户确认移除或提交的草稿轮次
     * @param digest 提交时的快照摘要，用户主动移除旧稿时传 null
     * @throws ResponseStatusException 轮次已变化或快照不匹配时返回 HTTP 409
     * @author WangYunL
     * @since 2026-12-19
     */
    public void remove(String owner, String source, String revision, String digest) {
        requireRevision(revision);
        int changed = access(() -> digest == null ? jdbc.update(REMOVE, owner, source, revision)
            : jdbc.update(CONSUME, owner, source, revision, digest));
        if (changed != 1) {
            throw conflict();
        }
    }

    /**
     * 在数据库比较前排除不符合轮次格式的字符串，避免排序规则忽略大小写或尾部空格。
     *
     * @param revision 预期的草稿轮次
     * @throws ResponseStatusException 轮次无效时返回 HTTP 409
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void requireRevision(String revision) {
        if (!REVISION.matcher(revision).matches()) {
            throw conflict();
        }
    }

    /**
     * 将并发创建和数据库部署问题转换为不含字段内容的业务提示。
     *
     * @param operation 草稿读写操作
     * @param <T> 操作结果类型
     * @return 操作成功时的查询结果或变更行数
     * @author WangYunL
     * @since 2026-12-19
     */
    private static <T> T access(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DuplicateKeyException concurrent) {
            throw conflict();
        } catch (DataAccessException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "个人表单草稿暂不可用，请检查数据库配置及对应的 PDF 表单草稿建表脚本", unavailable);
        }
    }

    /**
     * 生成并发修改和版本不一致共用的冲突提示。
     *
     * @return HTTP 409 异常
     * @author WangYunL
     * @since 2026-12-19
     */
    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "草稿轮次或表单版本已变化，请重新读取草稿后再操作");
    }

    /**
     * 无字段值的个人草稿摘要。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    static final class Summary {
        public final String sourceId;
        public final Instant updatedAt;

        /**
         * 将数据库时间戳转为统一的提交记录时间格式。
         *
         * @param sourceId 源文件标识
         * @param time 以毫秒表示的保存时间
         * @author WangYunL
         * @since 2026-12-19
         */
        Summary(String sourceId, long time) {
            this.sourceId = sourceId;
            this.updatedAt = Instant.ofEpochMilli(time);
        }
    }

    /**
     * 草稿存储记录，字段正文只在版本兼容时可见。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    static final class Row {
        final String revision;
        final long updatedAt;
        final String values;

        /**
         * 保留读写时的轮次、时间和字段正文。
         *
         * @param revision 当前草稿轮次
         * @param updatedAt 以毫秒表示的保存时间
         * @param values 字段 JSON，快照不一致时为 null
         * @author WangYunL
         * @since 2026-12-19
         */
        Row(String revision, long updatedAt, String values) {
            this.revision = revision;
            this.updatedAt = updatedAt;
            this.values = values;
        }
    }
}
