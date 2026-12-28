package com.se100.clinic.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.shared.error.BusinessException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Talks to a local stand-in for the Cloudinary upload API, never to the real service. */
class DoctorPhotoStorageTest {

  private static final byte[] IMAGE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};

  private HttpServer server;
  private final List<String> requests = new ArrayList<>();

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  private DoctorPhotoStorage storageAnswering(int status, String body) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String sent =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
          requests.add(exchange.getRequestURI().getPath() + "\n" + sent);
          byte[] reply = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, reply.length);
          exchange.getResponseBody().write(reply);
          exchange.close();
        });
    server.start();
    return new DoctorPhotoStorage(
        "cloudinary://123:secret@demo?upload_prefix=http://127.0.0.1:"
            + server.getAddress().getPort());
  }

  private static void assertFailsWith(DoctorErrorCode expected, Runnable call) {
    assertThatThrownBy(call::run)
        .isInstanceOf(BusinessException.class)
        .extracting(e -> ((BusinessException) e).getErrorCode())
        .isEqualTo(expected);
  }

  @Test
  void upload_shouldOverwriteTheSameAsset_andReturnItsSecureUrl() throws IOException {
    DoctorPhotoStorage storage =
        storageAnswering(200, "{\"secure_url\":\"https://res.cloudinary.com/demo/a.jpg\"}");

    String url = storage.upload("doctors/abc", IMAGE);

    assertThat(url).isEqualTo("https://res.cloudinary.com/demo/a.jpg");
    assertThat(requests).hasSize(1);
    assertThat(requests.getFirst())
        .startsWith("/v1_1/demo/image/upload")
        .contains("doctors/abc", "name=\"overwrite\"");
  }

  @Test
  void upload_whenCloudinaryRejects_shouldFailWithUploadFailed() throws IOException {
    DoctorPhotoStorage storage =
        storageAnswering(401, "{\"error\":{\"message\":\"Invalid Signature\"}}");

    assertFailsWith(
        DoctorErrorCode.DOCTOR_PHOTO_UPLOAD_FAILED, () -> storage.upload("doctors/abc", IMAGE));
  }

  @Test
  void upload_whenNotConfiguredOrMalformed_shouldFailAsUnavailable() {
    for (String url : List.of("", "  ", "CLOUDINARY_URL=cloudinary://1:s@demo")) {
      DoctorPhotoStorage storage = new DoctorPhotoStorage(url);

      assertFailsWith(
          DoctorErrorCode.DOCTOR_PHOTO_UPLOAD_UNAVAILABLE,
          () -> storage.upload("doctors/abc", IMAGE));
    }
  }
}
