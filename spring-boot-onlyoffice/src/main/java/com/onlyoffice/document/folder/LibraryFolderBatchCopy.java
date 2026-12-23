package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFileManagement;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** 核对批量复制来源及容量，按顺序发布同格式副本并为重试保留稳定副本标识。@author WangYunL */
@Service
class LibraryFolderBatchCopy {
    private static final Logger LOG = LoggerFactory.getLogger(LibraryFolderBatchCopy.class);
    private static final long MAX_BYTES = 200L * 1024 * 1024;
    private final LibraryFolderStore folders;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final DocumentFileManagement fileManagement;
    private final LibraryFolderIntakeService intake;

    LibraryFolderBatchCopy(LibraryFolderStore folders, LocalDocumentStore documents, ReportDocumentAccess reports,
                           DocumentFileManagement fileManagement, LibraryFolderIntakeService intake) {
        this.folders = folders;
        this.documents = documents;
        this.reports = reports;
        this.fileManagement = fileManagement;
        this.intake = intake;
    }

    List<Result> copy(String folder, JsonNode request) throws IOException {
        LibraryFolderIntakeService.requireAuthority();
        LibraryFolderBatchCopyRequest batch = new LibraryFolderBatchCopyRequest(request);
        synchronized (reports.writeLock()) {
            LibraryFolderCopyNames names = destinationNames(folder);
            Map<String, Result> results = new LinkedHashMap<>(batch.files.size());
            List<Pending> plan = plan(folder, batch, results);
            for (Pending file : plan) {
                results.put(file.source.getId(), publish(folder, file, names));
            }
            return batch.files.stream().map(file -> results.get(file.id)).collect(Collectors.toList());
        }
    }

    private LibraryFolderCopyNames destinationNames(String folder) throws IOException {
        List<String> fileIds = folders.locked(() -> {
            new LibraryFolderTree(folders.folders()).require(folder);
            return folders.locations().entrySet().stream().filter(entry -> folder.equals(entry.getValue()))
                .map(Map.Entry::getKey).collect(Collectors.toList());
        });
        LibraryFolderCopyNames names = new LibraryFolderCopyNames();
        for (String id : fileIds) {
            if (documents.containsStored(id)) {
                names.reserve(documents.requireStored(id).getName());
            }
        }
        return names;
    }

    /** 已发布副本直接回执；待发布文件经容量校验后才开始写入。@author WangYunL */
    private List<Pending> plan(String folder, LibraryFolderBatchCopyRequest batch, Map<String, Result> results) {
        List<Pending> pending = new ArrayList<>(batch.files.size());
        long total = 0;
        for (LibraryFolderBatchCopyRequest.Source file : batch.files) {
            String id = resultId(folder, batch.operationId, file.id);
            Pending item = checkedSource(file, id, results);
            if (item != null) {
                total += item.source.getSize();
                pending.add(item);
            }
        }
        if (total > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "本批待复制文件总大小超过 200 MB");
        }
        return pending;
    }

    private Pending checkedSource(LibraryFolderBatchCopyRequest.Source file, String id, Map<String, Result> results) {
        try {
            LocalDocumentStore.Document existing = documents.findConversionResult(id);
            if (existing != null) {
                results.put(file.id, Result.copied(file.id, existing));
                return null;
            }
            LocalDocumentStore.Document source = fileManagement.requireOrdinary(file.id);
            if (!file.name.equals(source.getName())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原文件已改名，请刷新后重新选择");
            }
            return new Pending(source, id);
        } catch (ResponseStatusException failure) {
            results.put(file.id, Result.failed(file.id, failure));
        } catch (IOException failure) {
            results.put(file.id, readWriteFailed(file.id));
        }
        return null;
    }

    private Result publish(String folder, Pending file, LibraryFolderCopyNames names) {
        String sourceId = file.source.getId();
        try {
            String name = names.allocate(file.source.getName());
            return Result.copied(sourceId, intake.publishCopiedFile(folder, file.source, name, file.id));
        } catch (ResponseStatusException failure) {
            return Result.failed(sourceId, failure);
        } catch (IOException failure) {
            return readWriteFailed(sourceId);
        }
    }

    private static String resultId(String folder, String operation, String source) {
        String value = String.join("\n", "library-folder-batch-copy", SessionIdentity.username(), folder, operation, source);
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static Result readWriteFailed(String sourceId) {
        LOG.warn("批量复制中的一份普通文件暂时无法读取或发布");
        return new Result(sourceId, HttpStatus.INTERNAL_SERVER_ERROR.value(), "文件暂时无法读取或保存，请重试", null, null);
    }

    /** 待发布文件使用已核对的原件信息和稳定副本标识。@author WangYunL */
    private static final class Pending {
        private final LocalDocumentStore.Document source;
        private final String id;

        private Pending(LocalDocumentStore.Document source, String id) {
            this.source = source;
            this.id = id;
        }
    }

    /** 每项带来源文件标识，成功时返回副本标识和实际保存名称。@author WangYunL */
    static final class Result {
        public final String id;
        public final int status;
        public final String message;
        public final String copyId;
        public final String copyName;

        private Result(String id, int status, String message, String copyId, String copyName) {
            this.id = id;
            this.status = status;
            this.message = message;
            this.copyId = copyId;
            this.copyName = copyName;
        }

        private static Result copied(String id, LocalDocumentStore.Document file) {
            return new Result(id, HttpStatus.CREATED.value(), "", file.getId(), file.getName());
        }

        private static Result failed(String id, ResponseStatusException failure) {
            return new Result(id, failure.getStatus().value(), failure.getReason(), null, null);
        }
    }
}
