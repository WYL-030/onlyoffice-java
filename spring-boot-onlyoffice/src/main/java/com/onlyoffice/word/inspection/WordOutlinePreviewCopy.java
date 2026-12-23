package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordComparisonScope;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Document;

import java.io.IOException;
import java.nio.file.Path;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** 只把目标书签写入临时 DOCX，其他部件原样复制。@author WangYunL */
final class WordOutlinePreviewCopy {
    private WordOutlinePreviewCopy() {
    }

    static void write(ZipSecureFile source, Document body, Path target) throws IOException {
        String name = WordComparisonScope.BODY_PART;
        try (ZipArchiveOutputStream output = new ZipArchiveOutputStream(target.toFile())) {
            output.putArchiveEntry(new ZipArchiveEntry(name));
            XMLHelper.newTransformer().transform(new DOMSource(body), new StreamResult(output));
            output.closeArchiveEntry();
            source.copyRawEntries(output, entry -> !name.equals(entry.getName()));
        } catch (TransformerException failure) {
            throw new IOException("无法生成大纲定位副本", failure);
        }
    }
}
