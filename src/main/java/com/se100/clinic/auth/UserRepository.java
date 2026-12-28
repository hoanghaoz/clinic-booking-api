package com.se100.clinic.auth;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface UserRepository extends JpaRepository<User, Long> {

  boolean existsByEmailIgnoreCase(String email);

  boolean existsByUsernameIgnoreCase(String username);

  List<User> findAllByEmailIgnoreCase(String email);

  Optional<User> findByPublicId(UUID publicId);

  @Query(
      "select u from User u where u.username = :identifier or lower(u.email) = lower(:identifier)")
  List<User> findByUsernameOrEmail(@Param("identifier") String identifier);

  /**
   * Writes only the photo, so a slow upload cannot overwrite another change to the account. Clears
   * the persistence context: a later read in the same request must see the new URL.
   */
  @Transactional
  @Modifying(clearAutomatically = true)
  @Query("update User u set u.avatarUrl = :url where u.id = :id")
  void updateAvatarUrl(@Param("id") Long id, @Param("url") String url);

  /** Every active admin, locked: two admins cannot lock each other out at the same moment. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      select u from User u
      where u.role = com.se100.clinic.auth.enums.UserRole.ADMIN
        and u.status = com.se100.clinic.auth.enums.UserStatus.ACTIVE
      order by u.id
      """)
  List<User> lockActiveAdmins();

  /**
   * @param keyword a lower-case LIKE pattern matched against username and email
   */
  @Query(
      """
      select u from User u
      where (lower(u.username) like :keyword escape '\\' or lower(u.email) like :keyword escape '\\')
        and (:role is null or u.role = :role)
        and (:status is null or u.status = :status)
      """)
  Page<User> search(String keyword, UserRole role, UserStatus status, Pageable pageable);
}
