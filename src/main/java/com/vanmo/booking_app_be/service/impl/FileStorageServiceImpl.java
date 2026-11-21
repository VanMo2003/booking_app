package com.vanmo.booking_app_be.service.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.service.FileStorageService;

import lombok.extern.slf4j.Slf4j;

/**
 * Stores uploaded branch, room, dish and tour photos under {@code file.upload-dir}/hotels, served back as
 * {@code /uploads/hotels/<name>} by {@code WebConfig}.
 *
 * <p>Two things the old version got wrong, both reachable by any owner or manager account:
 *
 * <ul>
 *   <li>The stored name was {@code <millis>_<the name the client sent>}. A name with enough {@code ../} wrote the
 *       file outside the upload folder, anywhere the process could write. Now the client's name is ignored entirely:
 *       the file gets a random name, and the resolved path is checked to stay inside the folder.
 *   <li>Nothing checked what was uploaded. An .html or .svg file with a script in it was served back from the API's
 *       own origin - stored XSS, and free hosting for anything on the project's domain. Now the first bytes must be
 *       those of a JPEG, PNG, WEBP or GIF, and the extension comes from those bytes, never from the client.
 * </ul>
 */
@Slf4j
@Service
public class FileStorageServiceImpl implements FileStorageService {

    private final Path hotelsDir;

    public FileStorageServiceImpl(@Value("${file.upload-dir}") String uploadDir) {
        this.hotelsDir = Path.of(uploadDir).toAbsolutePath().normalize().resolve("hotels");
    }

    @Override
    public String uploadHotelImage(MultipartFile file) {
        byte[] bytes;
        try {
            bytes = file == null ? new byte[0] : file.getBytes();
        } catch (IOException e) {
            throw new AppException(ErrorCode.INVALID_IMAGE);
        }
        String extension = imageExtension(bytes);
        if (extension == null) {
            throw new AppException(ErrorCode.INVALID_IMAGE);
        }

        String fileName = UUID.randomUUID() + "." + extension;
        Path target = resolveInside(hotelsDir, fileName);
        try {
            Files.createDirectories(hotelsDir);
            Files.write(target, bytes);
        } catch (IOException e) {
            // The cause names paths on the server: it goes to the log, not to the caller.
            log.error("Cannot store upload {}", target, e);
            throw new AppException(ErrorCode.INTERNAL_ERROR);
        }
        return "/uploads/hotels/" + fileName;
    }

    /**
     * The extension for a JPEG, PNG, WEBP or GIF, read from the file's own first bytes; null for anything else. A
     * script renamed photo.png still starts with "<" and is refused.
     */
    static String imageExtension(byte[] b) {
        if (b == null || b.length < 12) {
            return null;
        }
        if (startsWith(b, 0, 0xFF, 0xD8, 0xFF)) {
            return "jpg";
        }
        if (startsWith(b, 0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "png";
        }
        if (startsWith(b, 0, 'G', 'I', 'F', '8') && (b[4] == '7' || b[4] == '9') && b[5] == 'a') {
            return "gif";
        }
        if (startsWith(b, 0, 'R', 'I', 'F', 'F') && startsWith(b, 8, 'W', 'E', 'B', 'P')) {
            return "webp";
        }
        return null;
    }

    /** Defence in depth: whatever name is passed in, the result must sit directly inside {@code dir}. */
    static Path resolveInside(Path dir, String fileName) {
        Path target = dir.resolve(fileName).normalize();
        if (!target.getParent().equals(dir.normalize())) {
            throw new AppException(ErrorCode.INVALID_IMAGE);
        }
        return target;
    }

    private static boolean startsWith(byte[] b, int offset, int... expected) {
        if (b.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((b[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
