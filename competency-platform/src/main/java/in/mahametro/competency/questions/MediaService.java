package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates, stores, and serves question and solution media files outside the WAR.
 */
@Service
public class MediaService {

    public static final long MAX_FILE_SIZE = 50L * 1024 * 1024; // 50MB

    private static final Map<String, Set<String>> ALLOWED_MIMES = Map.of(
            Media.KIND_IMAGE, Set.of("image/png", "image/jpeg", "image/gif", "image/webp"),
            Media.KIND_AUDIO, Set.of("audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/ogg", "audio/webm",
                    "audio/mp4", "audio/aac"),
            Media.KIND_VIDEO, Set.of("video/mp4", "video/webm", "video/ogg")
    );

    private static final Map<String, String> EXTENSION_BY_MIME = Map.ofEntries(
            Map.entry("image/png", ".png"),
            Map.entry("image/jpeg", ".jpg"),
            Map.entry("image/gif", ".gif"),
            Map.entry("image/webp", ".webp"),
            Map.entry("audio/mpeg", ".mp3"),
            Map.entry("audio/mp3", ".mp3"),
            Map.entry("audio/wav", ".wav"),
            Map.entry("audio/x-wav", ".wav"),
            Map.entry("audio/ogg", ".ogg"),
            Map.entry("audio/webm", ".webm"),
            Map.entry("audio/mp4", ".m4a"),
            Map.entry("audio/aac", ".aac"),
            Map.entry("video/mp4", ".mp4"),
            Map.entry("video/webm", ".webm"),
            Map.entry("video/ogg", ".ogv")
    );

    private final MediaRepository mediaRepository;
    private final AuditService audit;
    private final Path mediaDir;

    public MediaService(MediaRepository mediaRepository, AuditService audit,
            @Value("${app.media-dir:./data/media}") String mediaDirPath) {
        this.mediaRepository = mediaRepository;
        this.audit = audit;
        this.mediaDir = Paths.get(mediaDirPath).toAbsolutePath().normalize();
    }

    @Transactional
    public Media store(Employee owner, MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("The uploaded file is empty.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("File size exceeds 50MB limit.");
        }

        String rawMime = file.getContentType();
        String mime = (rawMime == null ? "" : rawMime.split(";")[0].trim().toLowerCase(Locale.ROOT));
        String kind = detectKind(mime);
        if (kind == null) {
            throw new IllegalArgumentException("File type " + mime + " is not supported. Only PNG/JPEG/GIF/WEBP images, audio, and video are allowed.");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            originalFilename = "media" + EXTENSION_BY_MIME.getOrDefault(mime, "");
        } else {
            originalFilename = Paths.get(originalFilename).getFileName().toString(); // remove any path elements
        }

        String ext = EXTENSION_BY_MIME.getOrDefault(mime, getExtension(originalFilename));
        String storedName = kind + "-" + UUID.randomUUID() + ext;

        try (java.io.PushbackInputStream pb = new java.io.PushbackInputStream(file.getInputStream(), 16)) {
            byte[] header = new byte[16];
            int n = pb.read(header, 0, header.length);
            if (n <= 0 || !matchesMagicSignature(mime, header, n)) {
                throw new IllegalArgumentException("File content signature does not match declared media type " + mime + ".");
            }
            pb.unread(header, 0, n);

            Files.createDirectories(mediaDir);
            Path targetPath = mediaDir.resolve(storedName).normalize();
            if (!targetPath.startsWith(mediaDir)) {
                throw new SecurityException("Invalid target path.");
            }
            Files.copy(pb, targetPath, StandardCopyOption.REPLACE_EXISTING);
        }

        Media media = new Media(kind, originalFilename, storedName, mime, file.getSize(), owner.getEmpId());
        media = mediaRepository.save(media);
        audit.record(owner.getEmpId(), "media_uploaded", "media", media.getId().toString(), originalFilename);
        return media;
    }

    public Resource loadAsResource(Media media) {
        Path filePath = mediaDir.resolve(media.getStoredName()).normalize();
        if (!filePath.startsWith(mediaDir) || !Files.exists(filePath) || !Files.isReadable(filePath)) {
            return null;
        }
        return new FileSystemResource(filePath);
    }

    public Media findById(Long id) {
        return mediaRepository.findById(id).orElse(null);
    }

    public Media findByStoredName(String storedName) {
        return mediaRepository.findByStoredName(storedName).orElse(null);
    }

    /**
     * Stores an IDP learning resource file: either a PDF book/manual or image/audio/video media.
     */
    @Transactional
    public Media storeStudyDocumentOrMedia(Employee owner, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("The uploaded file is empty.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("File size exceeds 50MB limit.");
        }
        String rawMime = file.getContentType();
        String mime = (rawMime == null ? "" : rawMime.split(";")[0].trim().toLowerCase(Locale.ROOT));
        String originalFilename = file.getOriginalFilename();
        String lowerName = originalFilename == null ? "" : originalFilename.toLowerCase(Locale.ROOT);

        boolean isPdf = "application/pdf".equals(mime)
                || (("application/octet-stream".equals(mime) || mime.isEmpty()) && lowerName.endsWith(".pdf"));
        if (!isPdf) {
            return store(owner, file);
        }

        if (originalFilename == null || originalFilename.isBlank()) {
            originalFilename = "study-book.pdf";
        } else {
            originalFilename = Paths.get(originalFilename).getFileName().toString();
        }
        String storedName = Media.KIND_DOCUMENT + "-" + UUID.randomUUID() + ".pdf";

        try (java.io.PushbackInputStream pb = new java.io.PushbackInputStream(file.getInputStream(), 16)) {
            byte[] header = new byte[16];
            int n = pb.read(header, 0, header.length);
            boolean pdfMagic = n >= 5 && header[0] == '%' && header[1] == 'P' && header[2] == 'D'
                    && header[3] == 'F' && header[4] == '-';
            if (!pdfMagic) {
                throw new IllegalArgumentException("Uploaded PDF does not have a valid %PDF- file signature.");
            }
            pb.unread(header, 0, n);
            Files.createDirectories(mediaDir);
            Path targetPath = mediaDir.resolve(storedName).normalize();
            if (!targetPath.startsWith(mediaDir)) {
                throw new SecurityException("Invalid target path.");
            }
            Files.copy(pb, targetPath, StandardCopyOption.REPLACE_EXISTING);
        }

        Media media = new Media(Media.KIND_DOCUMENT, originalFilename, storedName, "application/pdf", file.getSize(), owner.getEmpId());
        media = mediaRepository.save(media);
        audit.record(owner.getEmpId(), "idp_document_uploaded", "media", media.getId().toString(), originalFilename);
        return media;
    }

    private String detectKind(String mime) {
        for (Map.Entry<String, Set<String>> entry : ALLOWED_MIMES.entrySet()) {
            if (entry.getValue().contains(mime)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private boolean matchesMagicSignature(String mime, byte[] b, int len) {
        if ("image/png".equals(mime)) {
            return len >= 8 && b[0] == (byte) 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                    && b[4] == '\r' && b[5] == '\n' && b[6] == 0x1A && b[7] == '\n';
        }
        if ("image/jpeg".equals(mime)) {
            return len >= 3 && b[0] == (byte) 0xFF && b[1] == (byte) 0xD8 && b[2] == (byte) 0xFF;
        }
        if ("image/gif".equals(mime)) {
            return len >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8'
                    && (b[4] == '7' || b[4] == '9') && b[5] == 'a';
        }
        if ("image/webp".equals(mime)) {
            return len >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
        }
        if ("audio/mpeg".equals(mime) || "audio/mp3".equals(mime)) {
            return len >= 3 && ((b[0] == 'I' && b[1] == 'D' && b[2] == '3')
                    || (b[0] == (byte) 0xFF && (b[1] & 0xE0) == 0xE0));
        }
        if ("audio/wav".equals(mime) || "audio/x-wav".equals(mime)) {
            return len >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E';
        }
        if ("audio/ogg".equals(mime) || "video/ogg".equals(mime)) {
            return len >= 4 && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S';
        }
        if ("audio/webm".equals(mime) || "video/webm".equals(mime)) {
            return len >= 4 && b[0] == 0x1A && b[1] == 0x45 && b[2] == (byte) 0xDF && b[3] == (byte) 0xA3;
        }
        if ("audio/mp4".equals(mime) || "video/mp4".equals(mime)) {
            return len >= 8 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
        }
        if ("audio/aac".equals(mime)) {
            return len >= 2 && b[0] == (byte) 0xFF && (b[1] & 0xF0) == 0xF0;
        }
        return false;
    }

    private String getExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot).toLowerCase(Locale.ROOT) : "";
    }
}
