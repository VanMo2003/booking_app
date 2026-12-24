package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * Upload used to store {@code <millis>_<client's file name>} with no check of what the file was: a name with "../"
 * wrote outside the upload folder, and an .html/.svg with a script was served from the API's own origin.
 */
class FileStorageServiceImplTest {

    @TempDir
    Path root;

    private static byte[] png() {
        byte[] b = new byte[32];
        byte[] magic = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, b, 0, magic.length);
        return b;
    }

    private static byte[] jpeg() {
        byte[] b = new byte[32];
        b[0] = (byte) 0xFF;
        b[1] = (byte) 0xD8;
        b[2] = (byte) 0xFF;
        return b;
    }

    private static byte[] ascii(String s) {
        return Arrays.copyOf(s.getBytes(StandardCharsets.US_ASCII), Math.max(32, s.length()));
    }

    private FileStorageServiceImpl service() {
        return new FileStorageServiceImpl(root.toString() + "/");
    }

    @Test
    void theFourImageFormatsAreRecognisedByTheirOwnBytes() {
        assertThat(FileStorageServiceImpl.imageExtension(png())).isEqualTo("png");
        assertThat(FileStorageServiceImpl.imageExtension(jpeg())).isEqualTo("jpg");
        assertThat(FileStorageServiceImpl.imageExtension(ascii("GIF89a....."))).isEqualTo("gif");
        assertThat(FileStorageServiceImpl.imageExtension(ascii("GIF87a....."))).isEqualTo("gif");
        assertThat(FileStorageServiceImpl.imageExtension(ascii("RIFF\0\0\0\0WEBPVP8 ")))
                .isEqualTo("webp");
    }

    @Test
    void scriptsAndEverythingElseAreRefused() {
        assertThat(FileStorageServiceImpl.imageExtension(ascii("<html><script>alert(1)</script>")))
                .isNull();
        assertThat(FileStorageServiceImpl.imageExtension(ascii("<svg onload=alert(1)>")))
                .isNull();
        assertThat(FileStorageServiceImpl.imageExtension(ascii("RIFF\0\0\0\0WAVEfmt ")))
                .isNull();
        assertThat(FileStorageServiceImpl.imageExtension(new byte[3])).isNull();
        assertThat(FileStorageServiceImpl.imageExtension(null)).isNull();
    }

    @Test
    void anImageIsStoredUnderARandomNameWithTheExtensionOfItsBytes() throws Exception {
        String url = service().uploadHotelImage(new MockMultipartFile("file", "phong-101.jpeg", "image/png", png()));

        assertThat(url).matches("/uploads/hotels/[0-9a-f-]{36}\\.png");
        Path stored = root.resolve("hotels").resolve(url.substring("/uploads/hotels/".length()));
        assertThat(Files.readAllBytes(stored)).isEqualTo(png());
    }

    @Test
    void aTraversalNameIsIgnoredAndNothingIsWrittenOutsideTheFolder() throws Exception {
        String url =
                service().uploadHotelImage(new MockMultipartFile("file", "../../../../evil.html", "image/png", png()));

        assertThat(url).doesNotContain("..").doesNotContain("evil");
        try (Stream<Path> all = Files.walk(root)) {
            assertThat(all.filter(Files::isRegularFile)).singleElement().satisfies(p -> assertThat(p.getParent())
                    .isEqualTo(root.resolve("hotels")));
        }
    }

    @Test
    void aScriptNamedLikeAPhotoIsRefusedAndNotStored() throws Exception {
        MockMultipartFile disguised =
                new MockMultipartFile("file", "photo.png", "image/png", ascii("<script>steal()</script>"));

        assertThatThrownBy(() -> service().uploadHotelImage(disguised))
                .isInstanceOfSatisfying(
                        AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_IMAGE));
        assertThat(Files.exists(root.resolve("hotels"))).isFalse();
    }

    @Test
    void anEmptyUploadIsRefused() {
        assertThatThrownBy(() -> service().uploadHotelImage(new MockMultipartFile("file", new byte[0])))
                .isInstanceOf(AppException.class);
    }

    @Test
    void resolveInsideRefusesANameThatClimbsOut() {
        Path dir = root.resolve("hotels");

        assertThatThrownBy(() -> FileStorageServiceImpl.resolveInside(dir, "../escape.png"))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> FileStorageServiceImpl.resolveInside(dir, "sub/deeper.png"))
                .isInstanceOf(AppException.class);
        assertThat(FileStorageServiceImpl.resolveInside(dir, "ok.png")).isEqualTo(dir.resolve("ok.png"));
    }
}
