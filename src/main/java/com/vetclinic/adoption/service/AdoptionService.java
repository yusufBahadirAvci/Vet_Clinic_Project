package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.domain.state.IllegalStateTransitionException;
import com.vetclinic.adoption.domain.state.ListingState;
import com.vetclinic.adoption.event.ApplicationRejectedEvent;
import com.vetclinic.adoption.event.PetAdoptedEvent;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository.ListingCount;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.adoption.repository.AdoptionListingSpecifications;
import com.vetclinic.adoption.web.ApplicationForm;
import com.vetclinic.adoption.web.ApplicationItem;
import com.vetclinic.adoption.web.ListingDetails;
import com.vetclinic.adoption.web.ListingForm;
import com.vetclinic.adoption.web.ListingListItem;
import com.vetclinic.auth.CurrentUserService;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.common.InvalidContactException;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.Role;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Adoption listings in the vet panel, visitors' applications and the vet's decisions on them
 * (docs/decisions.md, decisions 16 and 17). Decisions publish {@link PetAdoptedEvent} and
 * {@link ApplicationRejectedEvent} inside the transaction; the listeners run only after it commits.
 */
@Service
public class AdoptionService {

    static final String PET_HAS_OWNER = "Only a pet without an owner can be listed for adoption.";
    static final String PET_ALREADY_LISTED = "This pet already has an adoption listing.";
    static final String NOT_EDITABLE = "An adopted or closed listing cannot be edited.";
    static final String NOT_ACCEPTING = "This listing is not accepting applications at the moment.";
    static final String CONTACT_REQUIRED = "Please enter an e-mail address or a phone number.";
    static final String ALREADY_APPLIED = "There is already a pending application for this listing with this contact.";
    static final String ALREADY_DECIDED = "This application has already been decided.";
    static final String STAFF_CONTACT = "This contact belongs to a staff account.";
    static final String OWNER_INACTIVE = "This owner account is deactivated. Reactivate it first.";
    static final String CONTACT_CONFLICT =
            "The applicant's contact details were registered by another record in the meantime. Please try again.";

    private static final Set<ListingStatus> NOT_EDITABLE_STATUSES =
            Set.of(ListingStatus.ADOPTED, ListingStatus.CLOSED);

    private final AdoptionListingRepository listingRepository;
    private final AdoptionApplicationRepository applicationRepository;
    private final PetRepository petRepository;
    private final UserRepository userRepository;
    private final CurrentUserService currentUserService;
    private final ContactNormalizer contactNormalizer;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public AdoptionService(AdoptionListingRepository listingRepository,
                           AdoptionApplicationRepository applicationRepository, PetRepository petRepository,
                           UserRepository userRepository, CurrentUserService currentUserService,
                           ContactNormalizer contactNormalizer, ApplicationEventPublisher events, Clock clock) {
        this.listingRepository = listingRepository;
        this.applicationRepository = applicationRepository;
        this.petRepository = petRepository;
        this.userRepository = userRepository;
        this.currentUserService = currentUserService;
        this.contactNormalizer = contactNormalizer;
        this.events = events;
        this.clock = clock;
    }

    /** Listings with this status (null = all), newest first, with their number of pending applications. */
    @Transactional(readOnly = true)
    public List<ListingListItem> list(ListingStatus status) {
        Map<Long, Long> pending = applicationRepository.countPerListing(ApplicationStatus.PENDING).stream()
                .collect(Collectors.toMap(ListingCount::getListingId, ListingCount::getTotal));
        Specification<AdoptionListing> spec = status == null ? Specification.unrestricted()
                : AdoptionListingSpecifications.statusIn(Set.of(status));
        return listingRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt", "id")).stream()
                .map(l -> new ListingListItem(l.getId(), l.getTitle(), l.getPet().getId(), l.getPet().getName(),
                        EnumLabels.of(l.getPet().getSpecies()), l.getStatus(), EnumLabels.of(l.getStatus()),
                        pending.getOrDefault(l.getId(), 0L), localTime(l.getCreatedAt()).toLocalDate()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ListingDetails getDetails(Long id) {
        AdoptionListing listing = findListing(id);
        Pet pet = listing.getPet();
        List<ApplicationItem> applications = applicationRepository.findAllByListingIdOrderByCreatedAt(id).stream()
                .map(a -> new ApplicationItem(a.getId(), a.getApplicantName(), a.getApplicantEmail(),
                        a.getApplicantPhone(), a.getMessage(), a.getStatus(), EnumLabels.of(a.getStatus()),
                        localTime(a.getCreatedAt())))
                .toList();
        return new ListingDetails(listing.getId(), listing.getTitle(), listing.getDescription(), listing.getStatus(),
                EnumLabels.of(listing.getStatus()), pet.getId(), pet.getName(), EnumLabels.of(pet.getSpecies()),
                pet.getPhotoUrl(), listing.getCreatedBy().getFullName(), localTime(listing.getCreatedAt()),
                localTime(listing.getUpdatedAt()), isEditable(listing),
                PublicAdoptionService.VISIBLE.contains(listing.getStatus()),
                ListingAction.allowedIn(listing.state()), canComplete(listing.state()), applications);
    }

    /** Name of the pet, if it may be listed; otherwise throws. */
    @Transactional(readOnly = true)
    public String requireListablePetName(Long petId) {
        return requireListablePet(petId).getName();
    }

    /** Creates a DRAFT listing for a pet without owner and without listing; returns the new id. */
    @Transactional
    public Long create(Long petId, ListingForm form) {
        AdoptionListing listing = new AdoptionListing();
        listing.setPet(requireListablePet(petId));
        listing.setStatus(ListingStatus.DRAFT);
        listing.setCreatedBy(currentUserService.requireUser());
        copy(form, listing);
        try {
            return listingRepository.saveAndFlush(listing).getId();
        } catch (DataIntegrityViolationException e) {
            // Two vets created a listing for the same pet at the same time (unique pet_id).
            throw new AdoptionRuleException(PET_ALREADY_LISTED);
        }
    }

    @Transactional(readOnly = true)
    public ListingForm getForm(Long id) {
        AdoptionListing listing = requireEditable(findListing(id));
        ListingForm form = new ListingForm();
        form.setTitle(listing.getTitle());
        form.setDescription(listing.getDescription());
        return form;
    }

    @Transactional
    public void update(Long id, ListingForm form) {
        AdoptionListing listing = requireEditable(lockListing(id));
        copy(form, listing);
        listing.setUpdatedAt(OffsetDateTime.now(clock));
    }

    /**
     * Changes the status through the State object; returns the new status.
     * Closing a listing also rejects its pending applications (decision 16 follow-up).
     */
    @Transactional
    public ListingStatus transition(Long id, ListingAction action) {
        AdoptionListing listing = lockListing(id);
        ListingStatus next = action.applyTo(listing.state());
        if (action == ListingAction.PUBLISH && listing.getPet().getOwner() != null) {
            throw new AdoptionRuleException(PET_HAS_OWNER);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        listing.setStatus(next);
        listing.setUpdatedAt(now);
        if (action == ListingAction.CLOSE) {
            rejectPending(id, null, now);
        }
        return next;
    }

    /**
     * Approves an application in one transaction: finds or creates the OWNER, transfers the pet, marks the listing
     * ADOPTED, approves the application and rejects every other pending application of the listing.
     * Any rule violation throws, so nothing is changed and no event reaches the listeners.
     */
    @Transactional
    public ApprovalResult approve(Long listingId, Long applicationId) {
        AdoptionListing listing = lockListing(listingId);
        AdoptionApplication application = requirePending(findApplication(listingId, applicationId));
        ListingStatus next = listing.state().complete();   // only ACTIVE and RESERVED may complete (decision 7)
        Pet pet = listing.getPet();
        if (pet.getOwner() != null) {
            throw new AdoptionRuleException(PET_HAS_OWNER);
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        User existing = findUserByContact(application);
        boolean created = existing == null;
        User owner = created ? createOwner(application, now) : requireActiveOwner(existing);

        pet.setOwner(owner);
        listing.setStatus(next);
        listing.setUpdatedAt(now);
        decide(application, ApplicationStatus.APPROVED, now);
        events.publishEvent(new PetAdoptedEvent(listing.getId(), pet.getId(), owner.getId(), created));
        rejectPending(listingId, applicationId, now);
        return new ApprovalResult(pet.getName(), owner.getId(), owner.getFullName(), created);
    }

    /** Rejects one pending application; the applicant is told after commit. */
    @Transactional
    public void reject(Long listingId, Long applicationId) {
        lockListing(listingId);   // serializes with approve() on the same listing
        AdoptionApplication application = requirePending(findApplication(listingId, applicationId));
        decide(application, ApplicationStatus.REJECTED, OffsetDateTime.now(clock));
        events.publishEvent(new ApplicationRejectedEvent(application.getId()));
    }

    /**
     * Saves a visitor's application as PENDING. The listing row is locked, so parallel submits of the same contact
     * cannot both pass the duplicate check and the listing cannot leave ACTIVE in the meantime.
     */
    @Transactional
    public void apply(Long listingId, ApplicationForm form) {
        AdoptionListing listing = lockListing(listingId);
        if (!PublicAdoptionService.VISIBLE.contains(listing.getStatus())) {
            throw notFound(listingId);
        }
        if (!listing.state().acceptsApplications() || listing.getPet().getOwner() != null) {
            throw new AdoptionRuleException(NOT_ACCEPTING);
        }

        Map<String, String> errors = new LinkedHashMap<>();
        String email = normalizeOrCollect(form.getEmail(), "email", contactNormalizer::normalizeEmail, errors);
        String phone = normalizeOrCollect(form.getPhone(), "phone", contactNormalizer::normalizePhone, errors);
        if (errors.isEmpty() && email == null && phone == null) {
            errors.put("email", CONTACT_REQUIRED);
            errors.put("phone", CONTACT_REQUIRED);
        }
        if (email != null && applicationRepository.existsByListingIdAndStatusAndApplicantEmail(
                listingId, ApplicationStatus.PENDING, email)) {
            errors.put("email", ALREADY_APPLIED);
        }
        if (phone != null && applicationRepository.existsByListingIdAndStatusAndApplicantPhone(
                listingId, ApplicationStatus.PENDING, phone)) {
            errors.put("phone", ALREADY_APPLIED);
        }
        if (!form.isKvkkConsent()) {
            errors.put("kvkkConsent", ApplicationForm.CONSENT_REQUIRED);
        }
        if (!errors.isEmpty()) {
            throw new FieldValidationException(errors);
        }

        AdoptionApplication application = new AdoptionApplication();
        application.setListing(listing);
        application.setApplicantName(form.getFullName().trim());
        application.setApplicantEmail(email);
        application.setApplicantPhone(phone);
        application.setMessage(form.getMessage() == null || form.getMessage().isBlank() ? null
                : form.getMessage().trim());
        application.setKvkkConsent(true);
        application.setStatus(ApplicationStatus.PENDING);
        applicationRepository.save(application);
    }

    private Pet requireListablePet(Long petId) {
        Pet pet = petRepository.findById(petId)
                .orElseThrow(() -> new NotFoundException("Pet not found: " + petId));
        if (pet.getOwner() != null) {
            throw new AdoptionRuleException(PET_HAS_OWNER);
        }
        if (listingRepository.findByPetId(petId).isPresent()) {
            throw new AdoptionRuleException(PET_ALREADY_LISTED);
        }
        return pet;
    }

    private AdoptionApplication findApplication(Long listingId, Long applicationId) {
        return applicationRepository.findByIdAndListingId(applicationId, listingId)
                .orElseThrow(() -> new NotFoundException("Application not found: " + applicationId));
    }

    private static AdoptionApplication requirePending(AdoptionApplication application) {
        if (application.getStatus() != ApplicationStatus.PENDING) {
            throw new AdoptionRuleException(ALREADY_DECIDED);
        }
        return application;
    }

    private static void decide(AdoptionApplication application, ApplicationStatus status, OffsetDateTime now) {
        application.setStatus(status);
        application.setDecidedAt(now);
    }

    /** Rejects the listing's pending applications except {@code keepId} (may be null) and publishes an event each. */
    private void rejectPending(Long listingId, Long keepId, OffsetDateTime now) {
        for (AdoptionApplication other
                : applicationRepository.findAllByListingIdAndStatus(listingId, ApplicationStatus.PENDING)) {
            if (other.getId().equals(keepId)) {
                continue;
            }
            decide(other, ApplicationStatus.REJECTED, now);
            events.publishEvent(new ApplicationRejectedEvent(other.getId()));
        }
    }

    /** The user with the applicant's e-mail, else the one with the applicant's phone, else null. */
    private User findUserByContact(AdoptionApplication application) {
        String email = application.getApplicantEmail();
        String phone = application.getApplicantPhone();
        User byEmail = email == null ? null : userRepository.findByEmail(email).orElse(null);
        if (byEmail != null) {
            return byEmail;
        }
        return phone == null ? null : userRepository.findByPhone(phone).orElse(null);
    }

    /** An existing user is used as is: their contact details are never changed (TASKS.md Y6 conflict rule). */
    private static User requireActiveOwner(User user) {
        if (user.getRole() != Role.OWNER) {
            throw new AdoptionRuleException(STAFF_CONTACT);
        }
        if (!user.isActive()) {
            throw new AdoptionRuleException(OWNER_INACTIVE);
        }
        return user;
    }

    /**
     * A new OWNER from the application. Only called when neither contact matched a user, so both are free; a
     * contact that belongs to another user is never copied. If a parallel request registers one of them first, the
     * unique constraint fails and the whole approval rolls back.
     */
    private User createOwner(AdoptionApplication application, OffsetDateTime now) {
        User owner = new User();
        owner.setRole(Role.OWNER);
        owner.setActive(true);
        owner.setFullName(application.getApplicantName());
        owner.setEmail(application.getApplicantEmail());
        owner.setPhone(application.getApplicantPhone());
        owner.setKvkkConsentAt(now);
        try {
            return userRepository.saveAndFlush(owner);
        } catch (DataIntegrityViolationException e) {
            throw new AdoptionRuleException(CONTACT_CONFLICT);
        }
    }

    /** Asks the State object, like {@link ListingAction#allowedIn}: may an application be approved now? */
    private static boolean canComplete(ListingState state) {
        try {
            state.complete();
            return true;
        } catch (IllegalStateTransitionException e) {
            return false;
        }
    }

    private AdoptionListing findListing(Long id) {
        return listingRepository.findById(id).orElseThrow(() -> notFound(id));
    }

    private AdoptionListing lockListing(Long id) {
        return listingRepository.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
    }

    private static NotFoundException notFound(Long id) {
        return new NotFoundException("Listing not found: " + id);
    }

    private static boolean isEditable(AdoptionListing listing) {
        return !NOT_EDITABLE_STATUSES.contains(listing.getStatus());
    }

    private static AdoptionListing requireEditable(AdoptionListing listing) {
        if (!isEditable(listing)) {
            throw new AdoptionRuleException(NOT_EDITABLE);
        }
        return listing;
    }

    private static void copy(ListingForm form, AdoptionListing listing) {
        listing.setTitle(form.getTitle().trim());
        listing.setDescription(form.getDescription().trim());
    }

    private LocalDateTime localTime(OffsetDateTime time) {
        return time.atZoneSameInstant(clock.getZone()).toLocalDateTime();
    }

    /** Blank → null; invalid → error collected under the field name. */
    private static String normalizeOrCollect(String raw, String field, UnaryOperator<String> normalizer,
                                             Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return normalizer.apply(raw);
        } catch (InvalidContactException e) {
            errors.put(field, e.getMessage());
            return null;
        }
    }
}
