package com.onlyoffice.document.activity;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;

/** 仅对 H2 自动建表，外部数据库由管理员执行对应的建表脚本。@author WangYunL */
@Component
class DocumentActivitySchema implements InitializingBean {
    private static final String CHECK_SCHEMA = "SELECT user_key, document_id, favorite, opened_at FROM oo_document_activity WHERE 1 = 0";
    private final DataSource dataSource;

    DocumentActivitySchema(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * 初始化 H2 的工作台表和个人表单草稿，检查基础活动表的读取权限。
     *
     * @throws SQLException 无法连接工作台数据库或读取活动表
     * @author WangYunL
     * @since 2026-12-19
     */
    @Override
    public void afterPropertiesSet() throws SQLException {
        boolean h2;
        try (Connection connection = dataSource.getConnection()) {
            h2 = "H2".equals(connection.getMetaData().getDatabaseProductName());
        }
        if (h2) {
            new ResourceDatabasePopulator(new ClassPathResource("db/workspace-activity-h2.sql"),
                new ClassPathResource("db/workspace-document-template-h2.sql"),
                new ClassPathResource("db/workspace-document-share-h2.sql"),
                new ClassPathResource("db/workspace-pdf-form-h2.sql"),
                new ClassPathResource("db/workspace-pdf-form-draft-h2.sql"),
                new ClassPathResource("db/workspace-pdf-reading-bookmark-h2.sql"),
                new ClassPathResource("db/workspace-document-tag-h2.sql"),
                new ClassPathResource("db/workspace-comparison-review-h2.sql"),
                new ClassPathResource("db/workspace-comparison-review-note-h2.sql"),
                new ClassPathResource("db/workspace-pdf-comparison-position-h2.sql"),
                new ClassPathResource("db/workspace-comparison-recent-h2.sql"),
                new ClassPathResource("db/workspace-comparison-position-h2.sql"),
                new ClassPathResource("db/workspace-comparison-pin-h2.sql"),
                new ClassPathResource("db/workspace-library-folder-h2.sql"),
                new ClassPathResource("db/workspace-library-folder-favorite-h2.sql"),
                new ClassPathResource("db/workspace-library-saved-view-h2.sql"),
                new ClassPathResource("db/workspace-workbook-filter-preset-h2.sql"),
                new ClassPathResource("db/workspace-workbook-print-preset-h2.sql")).execute(dataSource);
        }
        // 启动时核对表与读取权限，避免连错 schema 后到使用收藏时才发现。@author WangYunL
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeQuery(CHECK_SCHEMA).close();
        } catch (SQLException failure) {
            throw new SQLException("无法读取个人活动表，请确认数据库配置及对应建表脚本", failure);
        }
    }
}
