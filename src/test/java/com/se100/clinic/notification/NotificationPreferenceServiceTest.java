package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.notification.NotificationDtos.PreferenceItem;
import com.se100.clinic.notification.NotificationDtos.PreferenceResponse;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.shared.error.BusinessException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NotificationPreferenceServiceTest {

  private static final Long USER_ID = 7L;

  @Mock private NotificationPreferenceRepository repository;

  private NotificationPreferenceService service;

  @BeforeEach
  void setUp() {
    service = new NotificationPreferenceService(repository);
  }

  @Test
  void list_shouldEnableEveryChannel_whenUserNeverChangedAnything() {
    when(repository.findByUserId(USER_ID)).thenReturn(List.of());

    List<PreferenceResponse> result = service.list(USER_ID);

    assertThat(result).isNotEmpty().allMatch(PreferenceResponse::enabled);
    assertThat(result).allMatch(p -> p.type().isUserMutable());
    // Two channels for each mutable type.
    assertThat(result)
        .extracting(PreferenceResponse::channel)
        .contains(NotificationChannel.IN_APP, NotificationChannel.EMAIL);
  }

  @Test
  void list_shouldShowStoredChoice() {
    when(repository.findByUserId(USER_ID))
        .thenReturn(
            List.of(
                new NotificationPreference(
                    USER_ID, NotificationType.SYSTEM, NotificationChannel.EMAIL, false)));

    List<PreferenceResponse> result = service.list(USER_ID);

    assertThat(result)
        .filteredOn(p -> p.type() == NotificationType.SYSTEM)
        .extracting(PreferenceResponse::channel, PreferenceResponse::enabled)
        .containsExactlyInAnyOrder(
            tuple(NotificationChannel.IN_APP, true), tuple(NotificationChannel.EMAIL, false));
  }

  @Test
  void update_shouldInsertRow_whenNoChoiceStoredYet() {
    when(repository.findByUserIdAndTypeAndChannel(
            USER_ID, NotificationType.SYSTEM, NotificationChannel.EMAIL))
        .thenReturn(Optional.empty());

    service.update(
        USER_ID,
        List.of(new PreferenceItem(NotificationType.SYSTEM, NotificationChannel.EMAIL, false)));

    ArgumentCaptor<NotificationPreference> saved =
        ArgumentCaptor.forClass(NotificationPreference.class);
    verify(repository).save(saved.capture());
    assertThat(saved.getValue().getUserId()).isEqualTo(USER_ID);
    assertThat(saved.getValue().getType()).isEqualTo(NotificationType.SYSTEM);
    assertThat(saved.getValue().getChannel()).isEqualTo(NotificationChannel.EMAIL);
    assertThat(saved.getValue().isEnabled()).isFalse();
  }

  @Test
  void update_shouldChangeExistingRow_withoutInsertingAnother() {
    NotificationPreference existing =
        new NotificationPreference(
            USER_ID, NotificationType.SYSTEM, NotificationChannel.EMAIL, false);
    when(repository.findByUserIdAndTypeAndChannel(
            USER_ID, NotificationType.SYSTEM, NotificationChannel.EMAIL))
        .thenReturn(Optional.of(existing));

    service.update(
        USER_ID,
        List.of(new PreferenceItem(NotificationType.SYSTEM, NotificationChannel.EMAIL, true)));

    assertThat(existing.isEnabled()).isTrue();
    verify(repository, never()).save(any());
  }

  @Test
  void update_shouldKeepLastChoice_whenPairRepeats() {
    when(repository.findByUserIdAndTypeAndChannel(
            USER_ID, NotificationType.SYSTEM, NotificationChannel.EMAIL))
        .thenReturn(Optional.empty());

    service.update(
        USER_ID,
        List.of(
            new PreferenceItem(NotificationType.SYSTEM, NotificationChannel.EMAIL, false),
            new PreferenceItem(NotificationType.SYSTEM, NotificationChannel.EMAIL, true)));

    ArgumentCaptor<NotificationPreference> saved =
        ArgumentCaptor.forClass(NotificationPreference.class);
    verify(repository).save(saved.capture());
    assertThat(saved.getValue().isEnabled()).isTrue();
  }

  @Test
  void update_shouldThrowBadRequest_andSaveNothing_whenTypeCannotBeMuted() {
    List<PreferenceItem> items =
        List.of(
            new PreferenceItem(NotificationType.SYSTEM, NotificationChannel.EMAIL, false),
            new PreferenceItem(
                NotificationType.APPOINTMENT_CONFIRMED, NotificationChannel.EMAIL, false));

    assertThatThrownBy(() -> service.update(USER_ID, items))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e ->
                assertThat(e.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NOTIFICATION_TYPE_NOT_MUTABLE));
    verify(repository, never()).save(any());
  }

  @Test
  void allowedChannels_shouldReturnBothChannels_whenNothingSwitchedOff() {
    when(repository.findDisabledChannels(USER_ID, NotificationType.SYSTEM)).thenReturn(List.of());

    assertThat(service.allowedChannels(USER_ID, NotificationType.SYSTEM))
        .containsExactlyInAnyOrder(NotificationChannel.IN_APP, NotificationChannel.EMAIL);
  }

  @Test
  void allowedChannels_shouldDropSwitchedOffChannel() {
    when(repository.findDisabledChannels(USER_ID, NotificationType.SYSTEM))
        .thenReturn(List.of(NotificationChannel.EMAIL));

    assertThat(service.allowedChannels(USER_ID, NotificationType.SYSTEM))
        .containsExactly(NotificationChannel.IN_APP);
  }

  @Test
  void allowedChannels_shouldIgnoreStoredChoices_whenTypeCannotBeMuted() {
    assertThat(service.allowedChannels(USER_ID, NotificationType.APPOINTMENT_CONFIRMED))
        .containsExactlyInAnyOrder(NotificationChannel.IN_APP, NotificationChannel.EMAIL);
    verifyNoInteractions(repository);
  }
}
