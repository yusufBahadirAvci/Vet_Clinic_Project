package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.domain.state.IllegalStateTransitionException;
import com.vetclinic.adoption.event.ApplicationRejectedEvent;
import com.vetclinic.adoption.event.PetAdoptedEvent;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.adoption.web.ApplicationForm;
import com.vetclinic.adoption.web.ListingDetails;
import com.vetclinic.adoption.web.ListingForm;
import com.vetclinic.adoption.web.ListingListItem;
import com.vetclinic.auth.CurrentUserService;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.support.TestData;
import com.vetclinic.user.domain.Role;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdoptionServiceTest {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-30T09:00:00Z"), ZoneId.of("Europe/Istanbul"));
    private static final OffsetDateTime OLD = OffsetDateTime.parse("2026-01-01T10:00:00+03:00");

    @Mock
    private AdoptionListingRepository listingRepository;
    @Mock
    private AdoptionApplicationRepository applicationRepository;
    @Mock
    private PetRepository petRepository;
    @Mock
    private CurrentUserService currentUserService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ApplicationEventPublisher events;

    private final User vet = TestData.vet("Dr. Vet", "vet@example.com");
    private final User owner = TestData.owner("Ayşe Demir", "ayse@example.com");
    private Pet pet;
    private AdoptionService service;

    @BeforeEach
    void setUp() {
        service = new AdoptionService(listingRepository, applicationRepository, petRepository, userRepository,
                currentUserService, new ContactNormalizer(), events, CLOCK);
        pet = TestData.pet("Buddy", Species.DOG, null);
        pet.setId(1L);
        vet.setId(50L);
        owner.setId(51L);
    }

    // --- create ---

    @Test
    void createSavesADraftOfTheCurrentVet() {
        when(petRepository.findById(1L)).thenReturn(Optional.of(pet));
        when(currentUserService.requireUser()).thenReturn(vet);
        when(listingRepository.saveAndFlush(any())).thenAnswer(inv -> {
            AdoptionListing l = inv.getArgument(0);
            l.setId(7L);
            return l;
        });

        assertThat(service.create(1L, listingForm(" Title ", " Text "))).isEqualTo(7L);

        ArgumentCaptor<AdoptionListing> saved = ArgumentCaptor.forClass(AdoptionListing.class);
        verify(listingRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ListingStatus.DRAFT);
        assertThat(saved.getValue().getPet()).isSameAs(pet);
        assertThat(saved.getValue().getCreatedBy()).isSameAs(vet);
        assertThat(saved.getValue().getTitle()).isEqualTo("Title");
        assertThat(saved.getValue().getDescription()).isEqualTo("Text");
    }

    @Test
    void petWithAnOwnerCannotBeListed() {
        pet.setOwner(owner);
        when(petRepository.findById(1L)).thenReturn(Optional.of(pet));

        assertThatThrownBy(() -> service.create(1L, listingForm("T", "D")))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.PET_HAS_OWNER);
        assertThatThrownBy(() -> service.requireListablePetName(1L)).hasMessage(AdoptionService.PET_HAS_OWNER);
        verify(listingRepository, never()).saveAndFlush(any());
    }

    @Test
    void petWithAListingCannotBeListedAgainEvenIfItIsClosed() {
        when(petRepository.findById(1L)).thenReturn(Optional.of(pet));
        when(listingRepository.findByPetId(1L)).thenReturn(Optional.of(listing(ListingStatus.CLOSED)));

        assertThatThrownBy(() -> service.create(1L, listingForm("T", "D")))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.PET_ALREADY_LISTED);
        verify(listingRepository, never()).saveAndFlush(any());
    }

    @Test
    void simultaneousCreateIsReportedAsAlreadyListed() {
        when(petRepository.findById(1L)).thenReturn(Optional.of(pet));
        when(currentUserService.requireUser()).thenReturn(vet);
        when(listingRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("unique"));

        assertThatThrownBy(() -> service.create(1L, listingForm("T", "D")))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.PET_ALREADY_LISTED);
    }

    @Test
    void unknownPetIsNotFound() {
        assertThatThrownBy(() -> service.create(99L, listingForm("T", "D"))).isInstanceOf(NotFoundException.class);
    }

    // --- list and details ---

    @Test
    void listShowsThePendingCountPerListing() {
        AdoptionListing withPending = listing(ListingStatus.ACTIVE);
        AdoptionListing without = listing(ListingStatus.DRAFT);
        without.setId(8L);
        when(listingRepository.findAll(any(Specification.class), any(Sort.class)))
                .thenReturn(List.of(withPending, without));
        when(applicationRepository.countPerListing(ApplicationStatus.PENDING)).thenReturn(List.of(
                new AdoptionApplicationRepository.ListingCount() {
                    @Override
                    public Long getListingId() {
                        return 7L;
                    }

                    @Override
                    public long getTotal() {
                        return 2;
                    }
                }));

        assertThat(service.list(null)).extracting(ListingListItem::pendingApplications).containsExactly(2L, 0L);
    }

    @Test
    void detailsContainTheValidActionsAndTheApplications() {
        AdoptionApplication application = new AdoptionApplication();
        application.setApplicantName("Kerem");
        application.setApplicantEmail("kerem@example.com");
        application.setStatus(ApplicationStatus.PENDING);
        application.setCreatedAt(OLD);
        when(listingRepository.findById(7L)).thenReturn(Optional.of(listing(ListingStatus.ACTIVE)));
        when(applicationRepository.findAllByListingIdOrderByCreatedAt(7L)).thenReturn(List.of(application));

        ListingDetails details = service.getDetails(7L);

        assertThat(details.actions()).containsExactly(ListingAction.RESERVE, ListingAction.CLOSE);
        assertThat(details.editable()).isTrue();
        assertThat(details.visible()).isTrue();
        assertThat(details.applications()).singleElement().satisfies(a -> {
            assertThat(a.name()).isEqualTo("Kerem");
            assertThat(a.statusLabel()).isEqualTo("Pending");
            assertThat(a.toString()).doesNotContain("Kerem", "kerem@example.com");
        });
    }

    // --- edit ---

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"ADOPTED", "CLOSED"})
    void adoptedAndClosedListingsCannotBeEdited(ListingStatus status) {
        AdoptionListing listing = listing(status);
        lenient().when(listingRepository.findById(7L)).thenReturn(Optional.of(listing));
        when(listingRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(listing));

        assertThatThrownBy(() -> service.getForm(7L)).hasMessage(AdoptionService.NOT_EDITABLE);
        assertThatThrownBy(() -> service.update(7L, listingForm("New", "New")))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.NOT_EDITABLE);
        assertThat(listing.getTitle()).isNotEqualTo("New");
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "ACTIVE", "RESERVED"})
    void openListingsCanBeEditedAndUpdatedAtComesFromTheClock(ListingStatus status) {
        AdoptionListing listing = locked(status);

        service.update(7L, listingForm("New", "Text"));

        assertThat(listing.getTitle()).isEqualTo("New");
        assertThat(listing.getStatus()).isEqualTo(status);
        assertThat(listing.getUpdatedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
    }

    // --- transitions ---

    @Test
    void validTransitionChangesTheStatusAndUpdatedAt() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);

        assertThat(service.transition(7L, ListingAction.RESERVE)).isEqualTo(ListingStatus.RESERVED);

        assertThat(listing.getStatus()).isEqualTo(ListingStatus.RESERVED);
        assertThat(listing.getUpdatedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
    }

    @Test
    void invalidTransitionThrowsAndChangesNothing() {
        AdoptionListing listing = locked(ListingStatus.ADOPTED);

        assertThatThrownBy(() -> service.transition(7L, ListingAction.PUBLISH))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ADOPTED);
        assertThat(listing.getUpdatedAt()).isEqualTo(OLD);
    }

    @Test
    void listingOfAPetWithAnOwnerCannotBePublished() {
        AdoptionListing listing = locked(ListingStatus.DRAFT);
        pet.setOwner(owner);

        assertThatThrownBy(() -> service.transition(7L, ListingAction.PUBLISH))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.PET_HAS_OWNER);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.DRAFT);
    }

    @Test
    void unknownListingIsNotFound() {
        assertThatThrownBy(() -> service.transition(99L, ListingAction.CLOSE)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.getDetails(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.apply(99L, application("a@b.co", null))).isInstanceOf(NotFoundException.class);
    }

    // --- apply ---

    @Test
    void applySavesAPendingApplicationWithNormalizedContacts() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        ApplicationForm form = application(" Kerem@Example.COM ", "0532 123 45 67");
        form.setMessage("  ");

        service.apply(7L, form);

        ArgumentCaptor<AdoptionApplication> saved = ArgumentCaptor.forClass(AdoptionApplication.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getListing()).isSameAs(listing);
        assertThat(saved.getValue().getApplicantName()).isEqualTo("Kerem Yıldız");
        assertThat(saved.getValue().getApplicantEmail()).isEqualTo("kerem@example.com");
        assertThat(saved.getValue().getApplicantPhone()).isEqualTo("+905321234567");
        assertThat(saved.getValue().getMessage()).isNull();
        assertThat(saved.getValue().isKvkkConsent()).isTrue();
        assertThat(saved.getValue().getStatus()).isEqualTo(ApplicationStatus.PENDING);
        assertThat(saved.getValue().getDecidedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"RESERVED", "ADOPTED"})
    void reservedAndAdoptedListingsRejectApplications(ListingStatus status) {
        locked(status);

        assertThatThrownBy(() -> service.apply(7L, application("kerem@example.com", null)))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.NOT_ACCEPTING);
        verify(applicationRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "CLOSED"})
    void draftAndClosedListingsDoNotExistForApplicants(ListingStatus status) {
        locked(status);

        assertThatThrownBy(() -> service.apply(7L, application("kerem@example.com", null)))
                .isInstanceOf(NotFoundException.class);
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void applyIsRejectedWhenThePetHasAnOwner() {
        locked(ListingStatus.ACTIVE);
        pet.setOwner(owner);

        assertThatThrownBy(() -> service.apply(7L, application("kerem@example.com", null)))
                .hasMessage(AdoptionService.NOT_ACCEPTING);
    }

    @Test
    void secondPendingApplicationWithTheSameEmailIsBlocked() {
        locked(ListingStatus.ACTIVE);
        when(applicationRepository.existsByListingIdAndStatusAndApplicantEmail(
                7L, ApplicationStatus.PENDING, "kerem@example.com")).thenReturn(true);

        assertThat(applyErrors(application("KEREM@example.com", null)))
                .containsExactly(Map.entry("email", AdoptionService.ALREADY_APPLIED));
    }

    @Test
    void secondPendingApplicationWithTheSamePhoneIsBlockedEvenWithAnotherEmail() {
        locked(ListingStatus.ACTIVE);
        when(applicationRepository.existsByListingIdAndStatusAndApplicantPhone(
                7L, ApplicationStatus.PENDING, "+905321234567")).thenReturn(true);

        assertThat(applyErrors(application("other@example.com", "5321234567")))
                .containsExactly(Map.entry("phone", AdoptionService.ALREADY_APPLIED));
    }

    @Test
    void atLeastOneContactIsRequired() {
        locked(ListingStatus.ACTIVE);

        assertThat(applyErrors(application(" ", ""))).containsOnlyKeys("email", "phone")
                .containsValue(AdoptionService.CONTACT_REQUIRED);
    }

    @Test
    void invalidContactsAreFieldErrors() {
        locked(ListingStatus.ACTIVE);

        assertThat(applyErrors(application("not-an-email", "12345"))).containsOnlyKeys("email", "phone");
    }

    @Test
    void consentIsRequired() {
        locked(ListingStatus.ACTIVE);
        ApplicationForm form = application("kerem@example.com", null);
        form.setKvkkConsent(false);

        assertThat(applyErrors(form)).containsOnlyKeys("kvkkConsent");
    }

    // --- approve ---

    @Test
    void approveTransfersThePetToTheExistingOwnerWithThatEmail() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        AdoptionApplication application = pending(10L, "Ayşe D.", "ayse@example.com", "+905321234567");
        when(userRepository.findByEmail("ayse@example.com")).thenReturn(Optional.of(owner));

        ApprovalResult result = service.approve(7L, 10L);

        assertThat(result).isEqualTo(new ApprovalResult("Buddy", 51L, "Ayşe Demir", false));
        assertThat(pet.getOwner()).isSameAs(owner);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ADOPTED);
        assertThat(listing.getUpdatedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(application.getDecidedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        // the existing owner's contact details and name stay as they are
        assertThat(owner.getEmail()).isEqualTo("ayse@example.com");
        assertThat(owner.getPhone()).isNull();
        assertThat(owner.getFullName()).isEqualTo("Ayşe Demir");
        verify(userRepository, never()).saveAndFlush(any());
        verify(userRepository, never()).findByPhone(any());
        verify(events).publishEvent(new PetAdoptedEvent(7L, 1L, 51L, false));
    }

    @Test
    void approveFindsTheOwnerByPhoneWhenTheEmailIsUnknown() {
        locked(ListingStatus.RESERVED);
        pending(10L, "Ayşe", "new@example.com", "+905321234567");
        when(userRepository.findByEmail("new@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhone("+905321234567")).thenReturn(Optional.of(owner));

        assertThat(service.approve(7L, 10L).ownerId()).isEqualTo(51L);

        assertThat(pet.getOwner()).isSameAs(owner);
        assertThat(owner.getEmail()).isEqualTo("ayse@example.com");
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void approveCreatesANewOwnerWhenNoUserHasTheContacts() {
        locked(ListingStatus.ACTIVE);
        pending(10L, "Kerem Yıldız", "kerem@example.com", "+905321234567");
        when(userRepository.saveAndFlush(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(60L);
            return u;
        });

        ApprovalResult result = service.approve(7L, 10L);

        assertThat(result).isEqualTo(new ApprovalResult("Buddy", 60L, "Kerem Yıldız", true));
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        User created = saved.getValue();
        assertThat(created.getRole()).isEqualTo(Role.OWNER);
        assertThat(created.isActive()).isTrue();
        assertThat(created.getFullName()).isEqualTo("Kerem Yıldız");
        assertThat(created.getEmail()).isEqualTo("kerem@example.com");
        assertThat(created.getPhone()).isEqualTo("+905321234567");
        assertThat(created.getKvkkConsentAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        assertThat(pet.getOwner()).isSameAs(created);
        verify(events).publishEvent(new PetAdoptedEvent(7L, 1L, 60L, true));
    }

    @Test
    void emailOfOneUserAndPhoneOfAnotherTransfersToTheEmailOwnerWithoutTouchingEither() {
        locked(ListingStatus.ACTIVE);
        User userA = TestData.owner("User A", "a@example.com");     // has no phone
        userA.setId(61L);
        User userB = TestData.owner("User B", null);
        userB.setId(62L);
        userB.setPhone("+905321234567");
        pending(10L, "Applicant", "a@example.com", "+905321234567");
        when(userRepository.findByEmail("a@example.com")).thenReturn(Optional.of(userA));

        assertThat(service.approve(7L, 10L).ownerId()).isEqualTo(61L);

        assertThat(pet.getOwner()).isSameAs(userA);
        assertThat(userA.getPhone()).isNull();                       // B's phone is not copied → no unique error
        assertThat(userB.getPhone()).isEqualTo("+905321234567");
        verify(userRepository, never()).saveAndFlush(any());
        verify(userRepository, never()).save(any());
        verify(userRepository, never()).findByPhone(any());
    }

    @Test
    void approveRejectsTheOtherPendingApplicationsAndPublishesOneEventEach() {
        locked(ListingStatus.ACTIVE);
        AdoptionApplication approved = pending(10L, "Ayşe", "ayse@example.com", null);
        AdoptionApplication other1 = application(11L, ApplicationStatus.PENDING);
        AdoptionApplication other2 = application(12L, ApplicationStatus.PENDING);
        when(userRepository.findByEmail("ayse@example.com")).thenReturn(Optional.of(owner));
        when(applicationRepository.findAllByListingIdAndStatus(7L, ApplicationStatus.PENDING))
                .thenReturn(List.of(approved, other1, other2));

        service.approve(7L, 10L);

        assertThat(approved.getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(List.of(other1, other2)).allSatisfy(a -> {
            assertThat(a.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
            assertThat(a.getDecidedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        });
        var order = inOrder(events);
        order.verify(events).publishEvent(new PetAdoptedEvent(7L, 1L, 51L, false));
        order.verify(events).publishEvent(new ApplicationRejectedEvent(11L));
        order.verify(events).publishEvent(new ApplicationRejectedEvent(12L));
        verify(events, never()).publishEvent(new ApplicationRejectedEvent(10L));
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "ADOPTED", "CLOSED"})
    void approveFailsWhenTheListingIsNotActiveOrReserved(ListingStatus status) {
        AdoptionListing listing = locked(status);
        AdoptionApplication application = pending(10L, "Ayşe", "ayse@example.com", null);

        assertThatThrownBy(() -> service.approve(7L, 10L)).isInstanceOf(IllegalStateTransitionException.class);

        assertNothingChanged(listing, application, status);
        verifyNoInteractions(userRepository);
    }

    @Test
    void contactOfAStaffAccountCannotAdopt() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        AdoptionApplication application = pending(10L, "Dr. Vet", "vet@example.com", null);
        when(userRepository.findByEmail("vet@example.com")).thenReturn(Optional.of(vet));

        assertThatThrownBy(() -> service.approve(7L, 10L))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.STAFF_CONTACT);

        assertNothingChanged(listing, application, ListingStatus.ACTIVE);
        assertThat(vet.getRole()).isEqualTo(Role.VET);
    }

    @Test
    void phoneOfAStaffAccountCannotAdoptEither() {
        locked(ListingStatus.ACTIVE);
        vet.setPhone("+905321234567");
        pending(10L, "Someone", null, "+905321234567");
        when(userRepository.findByPhone("+905321234567")).thenReturn(Optional.of(vet));

        assertThatThrownBy(() -> service.approve(7L, 10L)).hasMessage(AdoptionService.STAFF_CONTACT);
        assertThat(pet.getOwner()).isNull();
    }

    @Test
    void deactivatedOwnerIsNotReactivatedAndNothingIsTransferred() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        owner.setActive(false);
        AdoptionApplication application = pending(10L, "Ayşe", "ayse@example.com", null);
        when(userRepository.findByEmail("ayse@example.com")).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.approve(7L, 10L))
                .isInstanceOf(AdoptionRuleException.class).hasMessage(AdoptionService.OWNER_INACTIVE);

        assertThat(owner.isActive()).isFalse();
        assertNothingChanged(listing, application, ListingStatus.ACTIVE);
    }

    @Test
    void contactRegisteredInTheMeantimeIsAClearError() {
        locked(ListingStatus.ACTIVE);
        pending(10L, "Kerem", "kerem@example.com", null);
        when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("unique"));

        assertThatThrownBy(() -> service.approve(7L, 10L)).hasMessage(AdoptionService.CONTACT_CONFLICT);
        verifyNoInteractions(events);
    }

    @ParameterizedTest
    @EnumSource(value = ApplicationStatus.class, names = {"APPROVED", "REJECTED"})
    void decidedApplicationCannotBeDecidedAgain(ApplicationStatus status) {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        AdoptionApplication decided = application(10L, status);
        when(applicationRepository.findByIdAndListingId(10L, 7L)).thenReturn(Optional.of(decided));

        assertThatThrownBy(() -> service.approve(7L, 10L)).hasMessage(AdoptionService.ALREADY_DECIDED);
        assertThatThrownBy(() -> service.reject(7L, 10L)).hasMessage(AdoptionService.ALREADY_DECIDED);

        assertThat(decided.getStatus()).isEqualTo(status);
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        verifyNoInteractions(events, userRepository);
    }

    @Test
    void applicationOfAnotherListingIsNotFound() {
        locked(ListingStatus.ACTIVE);

        assertThatThrownBy(() -> service.approve(7L, 99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reject(7L, 99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.approve(98L, 10L)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(events);
    }

    // --- reject and close ---

    @Test
    void rejectSetsTheDecisionTimeAndPublishesTheEvent() {
        AdoptionListing listing = locked(ListingStatus.ACTIVE);
        AdoptionApplication application = pending(10L, "Kerem", "kerem@example.com", null);

        service.reject(7L, 10L);

        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(application.getDecidedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        assertThat(listing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        verify(events).publishEvent(new ApplicationRejectedEvent(10L));
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"ACTIVE", "RESERVED"})
    void closingAListingRejectsItsPendingApplications(ListingStatus status) {
        locked(status);
        AdoptionApplication first = application(11L, ApplicationStatus.PENDING);
        AdoptionApplication second = application(12L, ApplicationStatus.PENDING);
        when(applicationRepository.findAllByListingIdAndStatus(7L, ApplicationStatus.PENDING))
                .thenReturn(List.of(first, second));

        assertThat(service.transition(7L, ListingAction.CLOSE)).isEqualTo(ListingStatus.CLOSED);

        assertThat(List.of(first, second)).allSatisfy(a -> {
            assertThat(a.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
            assertThat(a.getDecidedAt()).isEqualTo(OffsetDateTime.now(CLOCK));
        });
        verify(events).publishEvent(new ApplicationRejectedEvent(11L));
        verify(events).publishEvent(new ApplicationRejectedEvent(12L));
    }

    @Test
    void otherTransitionsLeaveTheApplicationsAlone() {
        locked(ListingStatus.ACTIVE);

        service.transition(7L, ListingAction.RESERVE);

        verify(applicationRepository, never()).findAllByListingIdAndStatus(any(), any());
        verifyNoInteractions(events);
    }

    @ParameterizedTest
    @EnumSource(ListingStatus.class)
    void approveButtonsOnlyWhileTheStateAllowsCompletion(ListingStatus status) {
        when(listingRepository.findById(7L)).thenReturn(Optional.of(listing(status)));

        assertThat(service.getDetails(7L).approvable())
                .isEqualTo(status == ListingStatus.ACTIVE || status == ListingStatus.RESERVED);
    }

    private void assertNothingChanged(AdoptionListing listing, AdoptionApplication application,
                                      ListingStatus status) {
        assertThat(pet.getOwner()).isNull();
        assertThat(listing.getStatus()).isEqualTo(status);
        assertThat(listing.getUpdatedAt()).isEqualTo(OLD);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.PENDING);
        assertThat(application.getDecidedAt()).isNull();
        verify(userRepository, never()).saveAndFlush(any());
        verifyNoInteractions(events);
    }

    /** A pending application of listing 7 that {@code findByIdAndListingId} returns. */
    private AdoptionApplication pending(Long id, String name, String email, String phone) {
        AdoptionApplication application = application(id, ApplicationStatus.PENDING);
        application.setApplicantName(name);
        application.setApplicantEmail(email);
        application.setApplicantPhone(phone);
        when(applicationRepository.findByIdAndListingId(id, 7L)).thenReturn(Optional.of(application));
        return application;
    }

    private static AdoptionApplication application(Long id, ApplicationStatus status) {
        AdoptionApplication application = new AdoptionApplication();
        application.setId(id);
        application.setApplicantName("Applicant " + id);
        application.setApplicantEmail("applicant" + id + "@example.com");
        application.setKvkkConsent(true);
        application.setStatus(status);
        return application;
    }

    private Map<String, String> applyErrors(ApplicationForm form) {
        FieldValidationException e =
                catchThrowableOfType(FieldValidationException.class, () -> service.apply(7L, form));
        assertThat(e).isNotNull();
        verify(applicationRepository, never()).save(any());
        return e.getFieldErrors();
    }

    private AdoptionListing locked(ListingStatus status) {
        AdoptionListing listing = listing(status);
        when(listingRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(listing));
        return listing;
    }

    private AdoptionListing listing(ListingStatus status) {
        AdoptionListing listing = TestData.listing(pet, vet, status);
        listing.setId(7L);
        listing.setCreatedAt(OLD);
        listing.setUpdatedAt(OLD);
        return listing;
    }

    private static ListingForm listingForm(String title, String description) {
        ListingForm form = new ListingForm();
        form.setTitle(title);
        form.setDescription(description);
        return form;
    }

    private static ApplicationForm application(String email, String phone) {
        ApplicationForm form = new ApplicationForm();
        form.setFullName(" Kerem Yıldız ");
        form.setEmail(email);
        form.setPhone(phone);
        form.setKvkkConsent(true);
        return form;
    }
}
