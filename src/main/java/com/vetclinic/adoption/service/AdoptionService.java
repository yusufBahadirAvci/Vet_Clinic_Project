package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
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

/** Adoption listings in the vet panel and visitors' applications (docs/decisions.md, decision 16). */
@Service
public class AdoptionService {

    static final String PET_HAS_OWNER = "Only a pet without an owner can be listed for adoption.";
    static final String PET_ALREADY_LISTED = "This pet already has an adoption listing.";
    static final String NOT_EDITABLE = "An adopted or closed listing cannot be edited.";
    static final String NOT_ACCEPTING = "This listing is not accepting applications at the moment.";
    static final String CONTACT_REQUIRED = "Please enter an e-mail address or a phone number.";
    static final String ALREADY_APPLIED = "There is already a pending application for this listing with this contact.";

    private static final Set<ListingStatus> NOT_EDITABLE_STATUSES =
            Set.of(ListingStatus.ADOPTED, ListingStatus.CLOSED);

    private final AdoptionListingRepository listingRepository;
    private final AdoptionApplicationRepository applicationRepository;
    private final PetRepository petRepository;
    private final CurrentUserService currentUserService;
    private final ContactNormalizer contactNormalizer;
    private final Clock clock;

    public AdoptionService(AdoptionListingRepository listingRepository,
                           AdoptionApplicationRepository applicationRepository, PetRepository petRepository,
                           CurrentUserService currentUserService, ContactNormalizer contactNormalizer, Clock clock) {
        this.listingRepository = listingRepository;
        this.applicationRepository = applicationRepository;
        this.petRepository = petRepository;
        this.currentUserService = currentUserService;
        this.contactNormalizer = contactNormalizer;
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
                ListingAction.allowedIn(listing.state()), applications);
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

    /** Changes the status through the State object; returns the new status. */
    @Transactional
    public ListingStatus transition(Long id, ListingAction action) {
        AdoptionListing listing = lockListing(id);
        ListingStatus next = action.applyTo(listing.state());
        if (action == ListingAction.PUBLISH && listing.getPet().getOwner() != null) {
            throw new AdoptionRuleException(PET_HAS_OWNER);
        }
        listing.setStatus(next);
        listing.setUpdatedAt(OffsetDateTime.now(clock));
        return next;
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
