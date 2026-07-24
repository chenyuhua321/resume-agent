package com.jianli.resumeagent.service;

import org.apache.tika.Tika;
import org.apache.tika.exception.TikaException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

@Service
public class ResumeParseService {

    private static final Set<String> ALLOWED = Set.of("pdf", "doc", "docx", "txt", "md");
    private final Tika tika = new Tika();
    private final Path uploadDir;

    public ResumeParseService(Path uploadDir) {
        this.uploadDir = uploadDir;
    }

    public StoredResume storeAndExtract(String sessionId, MultipartFile file) throws IOException, TikaException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请上传非空简历文件");
        }
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "resume";
        String ext = extension(original);
        if (!ALLOWED.contains(ext)) {
            throw new IllegalArgumentException("仅支持 pdf/doc/docx/txt/md 文件");
        }

        Path sessionDir = uploadDir.resolve(sessionId);
        Files.createDirectories(sessionDir);
        Path target = sessionDir.resolve("source." + ext);
        file.transferTo(target);

        String text = extractNormalized(target);
        return new StoredResume(original, target.toString(), text);
    }

    /**
     * 仅保存版式模板 PDF（不解析为简历画像）。
     */
    public StoredResume storeTemplate(String sessionId, MultipartFile file) throws IOException, TikaException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请上传非空模板文件");
        }
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "template.pdf";
        String ext = extension(original);
        if (!"pdf".equals(ext) && !"doc".equals(ext) && !"docx".equals(ext)) {
            throw new IllegalArgumentException("版式模板仅支持 pdf/doc/docx");
        }
        Path sessionDir = uploadDir.resolve(sessionId);
        Files.createDirectories(sessionDir);
        Path target = sessionDir.resolve("template." + ext);
        file.transferTo(target);
        String text = extractNormalized(target);
        return new StoredResume(original, target.toString(), text);
    }

    private String extractNormalized(Path target) throws IOException, TikaException {
        String text;
        try (InputStream in = Files.newInputStream(target)) {
            text = tika.parseToString(in);
        }
        text = PdfTextNormalizer.normalize(text == null ? "" : text);
        if (text.length() > 40000) {
            text = text.substring(0, 40000);
        }
        return text;
    }

    private String extension(String name) {
        int idx = name.lastIndexOf('.');
        if (idx < 0) {
            return "";
        }
        return name.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    public record StoredResume(String originalFileName, String storedPath, String rawText) {
    }
}
