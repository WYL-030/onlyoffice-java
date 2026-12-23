package com.onlyoffice.editor.comparison.pdf;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 续看位置沿用个人核对的有序 PDF 快照权限及版本验证。@author WangYunL */
@Service
final class PdfComparisonPosition {
    private final PdfComparisonReview review;
    private final PdfComparisonPositionStore positions;

    PdfComparisonPosition(PdfComparisonReview review, PdfComparisonPositionStore positions) {
        this.review = review;
        this.positions = positions;
    }

    String read(JsonNode body) throws IOException {
        String scope = review.scope(body);
        try {
            String pair = positions.find(PdfComparisonReview.user(), scope);
            return PdfComparisonReview.validPair(pair) ? pair : "";
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    void save(JsonNode body) throws IOException {
        String pair = body.path("changeId").asText();
        if (!PdfComparisonReview.validPair(pair)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 续看页对无效");
        }
        String scope = review.scope(body);
        try {
            positions.save(PdfComparisonReview.user(), scope, pair);
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    private static ResponseStatusException unavailable(DataAccessException failure) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PDF 续看位置暂不可用，请检查数据库建表脚本", failure);
    }
}
