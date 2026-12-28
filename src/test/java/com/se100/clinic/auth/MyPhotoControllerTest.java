package com.se100.clinic.auth;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.se100.clinic.shared.error.GlobalExceptionHandler;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** HTTP contract of {@code /api/v1/auth/me/photo}. */
@ExtendWith(MockitoExtension.class)
class MyPhotoControllerTest {

  private static final String PATH = "/api/v1/auth/me/photo";

  @Mock private AvatarService avatars;
  @Mock private AuthenticatedUserService users;

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc =
        MockMvcBuilders.standaloneSetup(new MyPhotoController(avatars, users))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  void get_returnsTheCallersPhoto_orNull() throws Exception {
    when(users.userIdForPrincipal("an")).thenReturn(Optional.of(7L));
    when(avatars.urlOf(7L)).thenReturn(Optional.of("https://img/1"), Optional.empty());
    var caller = new TestingAuthenticationToken("an", null);

    mockMvc
        .perform(get(PATH).principal(caller))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.photoUrl").value("https://img/1"));
    mockMvc.perform(get(PATH).principal(caller)).andExpect(jsonPath("$.data.photoUrl").isEmpty());
  }

  @Test
  void put_uploadsForTheCallerOnly() throws Exception {
    byte[] bytes = {1, 2, 3};
    when(users.userIdForPrincipal("an")).thenReturn(Optional.of(7L));
    when(avatars.upload(7L, bytes)).thenReturn("https://img/2");

    mockMvc
        .perform(
            multipart(HttpMethod.PUT, PATH)
                .file(new MockMultipartFile("file", "a.jpg", "image/jpeg", bytes))
                .principal(new TestingAuthenticationToken("an", null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.photoUrl").value("https://img/2"));

    verify(avatars).upload(7L, bytes);
  }

  @Test
  void anonymousCaller_gets401() throws Exception {
    mockMvc
        .perform(get(PATH))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));

    verifyNoInteractions(avatars);
  }
}
