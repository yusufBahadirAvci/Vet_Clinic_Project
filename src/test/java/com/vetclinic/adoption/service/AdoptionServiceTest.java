package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.domain.state.IllegalStateTransitionException;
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
import com.vetclinic.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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

    private final User vet = TestData.vet("Dr. Vet", "vet@example.com");
    private final User owner = TestData.owner("Ayşe Demir", "ayse@example.com");
    private Pet pet;
    private AdoptionService service;

    @BeforeEach
    void setUp() {
        service = new AdoptionService(listingRepository, applicationRepository, petRepository, currentUserService,
                new ContactNormalizer(), CLOCK);
        pet = TestData.pet("Buddy", Species.DOG, null);
        pet.setId(1L);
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
