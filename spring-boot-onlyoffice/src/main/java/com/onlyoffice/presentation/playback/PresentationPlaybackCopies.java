package com.onlyoffice.presentation.playback;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** 在受控保存快照中读取和更新放映开关。@author WangYunL */
@Service
public final class PresentationPlaybackCopies {
    private final ConversionSourceStore sources;
    private final Semaphore processing = new Semaphore(1);

    PresentationPlaybackCopies(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public Summary summary(LocalDocumentStore.Document document) throws IOException {
        return snapshot(document, (path, revision, copy) -> new Summary(revision, copy.signed(), copy.switches(), copy.scope()));
    }

    public void write(LocalDocumentStore.Document document, PresentationPlaybackPlan plan, Path output) throws IOException {
        snapshot(document, (path, revision, copy) -> {
            if (!plan.revision.equals(revision)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新读取放映设置");
            }
            if (copy.signed()) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "演示文稿含数字签名，请使用未签名原稿");
            }
            PresentationPlaybackScope.Choice selected = copy.write(plan, path, output);
            if (selected != null) {
                verifyScope(output, selected, plan.newShow);
            }
            return null;
        });
    }

    /** 重新读取产物，确认写入的页段或自定义放映仍可解析。@author WangYunL */
    private static void verifyScope(Path output, PresentationPlaybackScope.Choice expected, PresentationCustomSequence sequence)
        throws IOException, OpenXML4JException {
        try (InputStream input = Files.newInputStream(output)) {
            OPCPackage result = OPCPackage.open(input);
            try {
                if (!new PresentationPlaybackPackage(result).scope().matches(expected, sequence)) {
                    throw new IOException("放映范围副本复核失败");
                }
            } finally {
                result.revert();
            }
        }
    }

    /** 通过输入流加载 OPC，显式放弃内存修改以避免写回来源。@author WangYunL */
    private <T> T snapshot(LocalDocumentStore.Document document, Work<T> work) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有演示文稿正在处理放映设置");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(document)) {
            PresentationSlideMap.validateArchive(source.path);
            try (InputStream input = Files.newInputStream(source.path)) {
                OPCPackage original = OPCPackage.open(input);
                try {
                    return work.apply(source.path, DocumentDigest.sha256(source.path), new PresentationPlaybackPackage(original));
                } finally {
                    original.revert();
                }
            }
        } catch (OpenXML4JException | IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法处理此演示文稿的放映设置", failure);
        } finally {
            processing.release();
        }
    }

    /** 对外展示版本、写出状态及可调整开关。@author WangYunL */
    public static final class Summary {
        public final String revision;
        public final boolean signed;
        public final Map<String, Boolean> settings;
        public final int slideCount;
        public final PresentationPlaybackScope.Choice scope;
        public final List<PresentationPlaybackScope.CustomShow> customShows;

        private Summary(String revision, boolean signed, Map<String, Boolean> settings, PresentationPlaybackScope scope) {
            this.revision = revision;
            this.signed = signed;
            this.settings = settings;
            slideCount = scope.slideCount;
            this.scope = scope.current;
            customShows = scope.customShows;
        }
    }

    /** 授权快照打开期间执行读取或写副本。@author WangYunL */
    @FunctionalInterface
    private interface Work<T> {
        /**
         * 读取或写出指定版本的放映设置。
         * @param path 保存快照的路径
         * @param revision 保存快照的摘要
         * @param copy 快照的属性读写入口
         * @return 当前操作的结果
         * @throws IOException 部件读写失败
         * @throws OpenXML4JException 包关系无效
         */
        T apply(Path path, String revision, PresentationPlaybackPackage copy) throws IOException, OpenXML4JException;
    }
}
