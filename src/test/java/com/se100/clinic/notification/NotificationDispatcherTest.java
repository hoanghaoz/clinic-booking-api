package com.se100.clinic.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.patient.PatientDtos.PatientContact;
import com.se100.clinic.patient.PatientService;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NotificationDispatcherTest {

  private static final Long PATIENT_ID = 3L;
  private static final Long USER_ID = 7L;

  @Mock private NotificationStrategy inApp;
  @Mock private NotificationStrategy email;
  @Mock private PatientService patientService;
  @Mock private NotificationPreferenceService preferences;

  private NotificationDispatcher dispatcher;

  @BeforeEach
  void setUp() {
    lenient().when(inApp.channel()).thenReturn(NotificationChannel.IN_APP);
    lenient().when(email.channel()).thenReturn(NotificationChannel.EMAIL);
    dispatcher = new NotificationDispatcher(List.of(inApp, email), patientService, preferences);
  }

  private static NotificationRequest request(NotificationType type) {
    return NotificationRequest.forAllChannels(type, PATIENT_ID, "Tiêu đề", "Nội dung", "key-1");
  }

  private void patientHasAccount() {
    when(patientService.findContact(PATIENT_ID))
        .thenReturn(Optional.of(new PatientContact(PATIENT_ID, USER_ID, "a@b.vn", "An")));
  }

  @Test
  void dispatch_shouldSendOnAllChannels_whenNoChoiceStored() {
    patientHasAccount();
    when(preferences.allowedChannels(USER_ID, NotificationType.SYSTEM))
        .thenReturn(EnumSet.allOf(NotificationChannel.class));
    NotificationRequest request = request(NotificationType.SYSTEM);

    dispatcher.dispatch(request);

    verify(inApp).sendNotification(request);
    verify(email).sendNotification(request);
  }

  @Test
  void dispatch_shouldSkipChannelUserSwitchedOff() {
    patientHasAccount();
    when(preferences.allowedChannels(USER_ID, NotificationType.SYSTEM))
        .thenReturn(Set.of(NotificationChannel.IN_APP));
    NotificationRequest request = request(NotificationType.SYSTEM);

    dispatcher.dispatch(request);

    verify(inApp).sendNotification(request);
    verify(email, never()).sendNotification(any());
  }

  @Test
  void dispatch_shouldSendNothing_whenUserSwitchedOffEveryChannel() {
    patientHasAccount();
    when(preferences.allowedChannels(USER_ID, NotificationType.SYSTEM)).thenReturn(Set.of());

    dispatcher.dispatch(request(NotificationType.SYSTEM));

    verify(inApp, never()).sendNotification(any());
    verify(email, never()).sendNotification(any());
  }

  @Test
  void dispatch_shouldIntersectPreferenceWithChannelsTheRequestNames() {
    patientHasAccount();
    when(preferences.allowedChannels(USER_ID, NotificationType.SYSTEM))
        .thenReturn(Set.of(NotificationChannel.IN_APP));
    NotificationRequest request =
        new NotificationRequest(
            NotificationType.SYSTEM,
            PATIENT_ID,
            "Tiêu đề",
            "Nội dung",
            "key-1",
            Set.of(NotificationChannel.EMAIL));

    dispatcher.dispatch(request);

    verify(inApp, never()).sendNotification(any());
    verify(email, never()).sendNotification(any());
  }

  @Test
  void dispatch_shouldNotLookUpPreferences_whenTypeCannotBeMuted() {
    NotificationRequest request = request(NotificationType.APPOINTMENT_CONFIRMED);

    dispatcher.dispatch(request);

    verify(inApp).sendNotification(request);
    verify(email).sendNotification(request);
    verifyNoInteractions(preferences, patientService);
  }

  @Test
  void dispatch_shouldSendOnAllChannels_whenPatientHasNoAccount() {
    when(patientService.findContact(PATIENT_ID))
        .thenReturn(Optional.of(new PatientContact(PATIENT_ID, null, "a@b.vn", "An")));
    NotificationRequest request = request(NotificationType.SYSTEM);

    dispatcher.dispatch(request);

    verify(inApp).sendNotification(request);
    verify(email).sendNotification(request);
    verifyNoInteractions(preferences);
  }
}
