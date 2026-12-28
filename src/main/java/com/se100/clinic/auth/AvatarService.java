package com.se100.clinic.auth;

import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — the one photo each account has, whatever its role.
 *
 * <p>{@link #upload} is deliberately not transactional: the upload is a slow network call and must
 * not hold a database connection, so only the repository calls around it open one.
 */
@Service
public class AvatarService {

  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
  private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

  private final UserRepository users;
  private final AvatarStorage storage;

  AvatarService(UserRepository users, AvatarStorage storage) {
    this.users = users;
    this.storage = storage;
  }

  /**
   * Replaces the account's photo. The caller decides who may do this for which account.
   *
   * @return the URL of the new photo
   */
  public String upload(Long userId, byte[] image) {
    requireImage(image);
    User user =
        users
            .findById(userId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        AuthErrorCode.ACCOUNT_NOT_FOUND, "Không tìm thấy tài khoản"));
    String url = storage.upload("avatars/" + user.getPublicId(), image);
    users.updateAvatarUrl(userId, url);
    return url;
  }

  @Transactional(readOnly = true)
  public Optional<String> urlOf(Long userId) {
    return users.findById(userId).map(User::getAvatarUrl);
  }

  /** Photo URLs by account id; accounts without a photo are left out. */
  @Transactional(readOnly = true)
  public Map<Long, String> urlsOf(Collection<Long> userIds) {
    return StreamSupport.stream(users.findAllById(userIds).spliterator(), false)
        .filter(user -> Objects.nonNull(user.getAvatarUrl()))
        .collect(Collectors.toMap(User::getId, User::getAvatarUrl));
  }

  /** Looks at the file's first bytes: the declared content type comes from the client. */
  private static void requireImage(byte[] file) {
    boolean accepted =
        matches(file, 0, JPEG)
            || matches(file, 0, PNG)
            || (matches(file, 0, RIFF) && matches(file, 8, WEBP));
    if (!accepted) {
      throw new BusinessException(
          AuthErrorCode.PHOTO_INVALID, "Ảnh phải là tệp JPG, PNG hoặc WebP");
    }
  }

  private static boolean matches(byte[] file, int offset, byte[] signature) {
    int end = offset + signature.length;
    return file.length >= end && Arrays.equals(file, offset, end, signature, 0, signature.length);
  }
}
