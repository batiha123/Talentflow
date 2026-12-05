package com.team.backend.controller;

import com.team.backend.entity.Candidat;
import com.team.backend.entity.Entreprise;
import com.team.backend.entity.UploadedFile;
import com.team.backend.entity.Utilisateur;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.UploadedFileRepository;
import com.team.backend.security.RateLimitService;
import com.team.backend.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/files")
public class FileStorageController {

    private static final Set<String> ALLOWED_CV_TYPES = Set.of("application/pdf");
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
        "image/png", "image/jpeg", "image/webp"
    );
    private static final Set<String> ALLOWED_FOLDERS = Set.of("cv", "logos", "photos");
    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024; // 5 MB
    private static final long MAX_PUBLIC_IMAGE_SIZE = 2 * 1024 * 1024; // 2 MB

    private static boolean hasValidPdfMagicBytes(byte[] bytes) {
        return bytes != null && bytes.length >= 5
            && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    private static boolean hasValidImageMagicBytes(byte[] bytes) {
        if (bytes == null || bytes.length < 12) return false;
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        boolean isPng = (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
        // JPEG: FF D8 FF
        boolean isJpg = (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF;
        // WEBP: RIFF....WEBP
        boolean isWebp = bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
            && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        return isPng || isJpg || isWebp;
    }

    private final Path uploadRoot;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final UploadedFileRepository uploadedFileRepository;
    private final SecurityUtils securityUtils;
    private final RateLimitService rateLimitService;

    public FileStorageController(
        @Value("${talentflow.storage.upload-dir:uploads}") String uploadDir,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        UploadedFileRepository uploadedFileRepository,
        SecurityUtils securityUtils,
        RateLimitService rateLimitService
    ) throws IOException {
        this.uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        Files.createDirectories(this.uploadRoot.resolve("cv"));
        Files.createDirectories(this.uploadRoot.resolve("logos"));
        Files.createDirectories(this.uploadRoot.resolve("photos"));
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.uploadedFileRepository = uploadedFileRepository;
        this.securityUtils = securityUtils;
        this.rateLimitService = rateLimitService;
    }

    @PostMapping("/upload")
    @Transactional
    public Map<String, String> uploadFile(
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "type", defaultValue = "cv") String type,
        HttpServletRequest httpRequest
    ) throws IOException {
        rateLimitService.checkRateLimit("file-upload-auth", httpRequest, 30, 600);
        Utilisateur u = securityUtils.getCurrentUtilisateur();

        if (file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le fichier téléchargé est vide.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La taille du fichier dépasse la limite autorisée de 5 Mo.");
        }

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document";
        String folder = (type.equalsIgnoreCase("photo") || type.equalsIgnoreCase("avatar"))
            ? "photos"
            : (type.equalsIgnoreCase("logo") ? "logos" : "cv");

        byte[] bytes = file.getBytes();
        if (folder.equals("cv")) {
            if ((!ALLOWED_CV_TYPES.contains(contentType) && !originalFilename.toLowerCase().endsWith(".pdf")) || !hasValidPdfMagicBytes(bytes)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Seuls les fichiers PDF valides sont acceptés pour les CV.");
            }
            contentType = "application/pdf";
        } else {
            if (!ALLOWED_IMAGE_TYPES.contains(contentType) || !hasValidImageMagicBytes(bytes)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Format d'image non supporté ou corrompu (PNG, JPG ou WEBP uniquement).");
            }
        }

        String ext = originalFilename.contains(".")
            ? originalFilename.substring(originalFilename.lastIndexOf('.')).toLowerCase()
            : (folder.equals("cv") ? ".pdf" : ".png");
        String safeFileName = UUID.randomUUID() + ext;

        // Persist bytes directly in database so files survive Render restarts/redeploys
        uploadedFileRepository.save(new UploadedFile(
            folder,
            safeFileName,
            originalFilename,
            contentType,
            bytes
        ));

        String fileUrl = "/api/files/" + folder + "/" + safeFileName;

        if (folder.equals("cv")) {
            Candidat c = candidatRepository.findByUtilisateurId(u.getId()).orElse(null);
            if (c != null) {
                c.setCvUrl(fileUrl);
                candidatRepository.save(c);
            }
        } else if (folder.equals("photos")) {
            Candidat c = candidatRepository.findByUtilisateurId(u.getId()).orElse(null);
            if (c != null) {
                c.setPhotoUrl(fileUrl);
                candidatRepository.save(c);
            }
        } else {
            Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId()).orElse(null);
            if (e != null) {
                e.setLogoUrl(fileUrl);
                entrepriseRepository.save(e);
            }
        }

        return Map.of(
            "url", fileUrl,
            "fileName", originalFilename,
            "contentType", contentType
        );
    }

    @PostMapping("/upload-public")
    @Transactional
    public Map<String, String> uploadPublicFile(
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "type", defaultValue = "logo") String type,
        HttpServletRequest httpRequest
    ) throws IOException {
        rateLimitService.checkRateLimit("file-upload-public", httpRequest, 10, 600);
        if (file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le fichier téléchargé est vide.");
        }
        if (file.getSize() > MAX_PUBLIC_IMAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La taille de l'image dépasse la limite autorisée de 2 Mo.");
        }

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "image";
        String folder = (type.equalsIgnoreCase("photo") || type.equalsIgnoreCase("avatar")) ? "photos" : "logos";
        byte[] bytes = file.getBytes();

        if (!ALLOWED_IMAGE_TYPES.contains(contentType) || !hasValidImageMagicBytes(bytes)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Format d'image non supporté ou corrompu (PNG, JPG ou WEBP uniquement).");
        }

        String ext = originalFilename.contains(".")
            ? originalFilename.substring(originalFilename.lastIndexOf('.')).toLowerCase()
            : ".png";
        String safeFileName = UUID.randomUUID() + ext;

        uploadedFileRepository.save(new UploadedFile(
            folder,
            safeFileName,
            originalFilename,
            contentType,
            bytes
        ));

        String fileUrl = "/api/files/" + folder + "/" + safeFileName;

        return Map.of(
            "url", fileUrl,
            "fileName", originalFilename,
            "contentType", contentType
        );
    }

    @GetMapping("/{folder}/{filename:.+}")
    @Transactional(readOnly = true)
    public ResponseEntity<Resource> serveFile(
        @PathVariable String folder,
        @PathVariable String filename
    ) throws IOException {
        if (!ALLOWED_FOLDERS.contains(folder)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Dossier invalide.");
        }

        // 1. Primary: serve persisted file from MySQL
        Optional<UploadedFile> stored = uploadedFileRepository.findByFolderAndFileName(folder, filename);
        if (stored.isPresent()) {
            UploadedFile f = stored.get();
            String safeDisplayName = (f.getOriginalName() != null && !f.getOriginalName().isBlank())
                ? f.getOriginalName().replaceAll("[^a-zA-Z0-9._-]", "_")
                : f.getFileName();
            return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.getContentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + safeDisplayName + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", "public, max-age=3600")
                .body(new ByteArrayResource(f.getData()));
        }

        // 2. Fallback: local disk if present (e.g., local dev)
        Path folderPath = this.uploadRoot.resolve(folder).normalize();
        Path filePath = folderPath.resolve(filename).normalize();
        if (!filePath.startsWith(folderPath)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Chemin de fichier invalide.");
        }
        if (!Files.exists(filePath)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Fichier introuvable.");
        }
        Resource resource = new UrlResource(filePath.toUri());
        String contentType = Files.probeContentType(filePath);
        if (contentType == null) {
            contentType = folder.equals("cv") ? "application/pdf" : "image/png";
        }
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(contentType))
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + resource.getFilename() + "\"")
            .body(resource);
    }

    public static byte[] buildProfessionalCvPdf(
        String nom, String titre, String email, String tel, String adresse,
        String bio, String competences, String experience, String formation
    ) {
        return "%PDF-1.4\n%%EOF\n".getBytes();
    }
}
