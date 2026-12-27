package com.se100.clinic.auth;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolve the authenticated principal to an internal user id for ownership checks. */
@Service
@RequiredArgsConstructor
public class AuthenticatedUserService {
  private final EntityManager entityManager;

  @Transactional(readOnly = true)
  public Optional<Long> userIdForPrincipal(String principalName) {
    List<Long> matches =
        entityManager
            .createQuery(
                "select u.id from User u where (u.username = :name or u.email = :name) and u.status = :status",
                Long.class)
            .setParameter("name", principalName)
            .setParameter("status", UserStatus.ACTIVE)
            .getResultList();
    return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
  }

  @Transactional(readOnly = true)
  public Optional<AuthDtos.AccountIdentity> identityForSubject(String subject) {
    UUID publicId;
    try {
      publicId = UUID.fromString(subject);
    } catch (IllegalArgumentException | NullPointerException invalid) {
      return Optional.empty();
    }
    return entityManager
        .createQuery(
            "select u from User u where u.publicId = :id and u.status = :status", User.class)
        .setParameter("id", publicId)
        .setParameter("status", UserStatus.ACTIVE)
        .getResultStream()
        .map(
            user ->
                new AuthDtos.AccountIdentity(
                    user.getId(), user.getUsername(), user.getRole().name()))
        .findFirst();
  }

  /** Role of the account with this internal id, or empty when no such account exists. */
  @Transactional(readOnly = true)
  public Optional<UserRole> roleForUserId(Long userId) {
    return entityManager
        .createQuery("select u.role from User u where u.id = :id", UserRole.class)
        .setParameter("id", userId)
        .getResultStream()
        .findFirst();
  }

  /** The accounts with these internal ids, in no particular order. */
  @Transactional(readOnly = true)
  public List<AuthDtos.AccountSummary> accounts(Collection<Long> userIds) {
    if (userIds.isEmpty()) {
      return List.of();
    }
    return entityManager
        .createQuery("select u from User u where u.id in :ids", User.class)
        .setParameter("ids", userIds)
        .getResultStream()
        .map(u -> new AuthDtos.AccountSummary(u.getId(), u.getUsername(), u.getEmail()))
        .toList();
  }

  /**
   * One page of active accounts with this role, by username.
   *
   * @param keyword case-insensitive "contains" match on username or email; blank = all
   * @param excludedIds accounts to leave out, e.g. those already linked to a profile
   */
  @Transactional(readOnly = true)
  public Page<AuthDtos.AccountSummary> activeAccounts(
      UserRole role, String keyword, Collection<Long> excludedIds, Pageable pageable) {
    String where =
        " from User u where u.role = :role and u.status = :status"
            + " and (lower(u.username) like :keyword escape '\\'"
            + " or lower(u.email) like :keyword escape '\\')"
            + (excludedIds.isEmpty() ? "" : " and u.id not in :excluded");
    var accounts =
        entityManager.createQuery("select u" + where + " order by u.username, u.id", User.class);
    var total = entityManager.createQuery("select count(u)" + where, Long.class);
    for (Query query : List.of(accounts, total)) {
      query
          .setParameter("role", role)
          .setParameter("status", UserStatus.ACTIVE)
          .setParameter("keyword", containing(keyword));
      if (!excludedIds.isEmpty()) {
        query.setParameter("excluded", excludedIds);
      }
    }
    var rows =
        accounts
            .setFirstResult((int) pageable.getOffset())
            .setMaxResults(pageable.getPageSize())
            .getResultStream()
            .map(u -> new AuthDtos.AccountSummary(u.getId(), u.getUsername(), u.getEmail()))
            .toList();
    return new PageImpl<>(rows, pageable, total.getSingleResult());
  }

  private static String containing(String keyword) {
    if (keyword == null || keyword.isBlank()) {
      return "%";
    }
    String escaped =
        keyword
            .trim()
            .toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return "%" + escaped + "%";
  }
}
