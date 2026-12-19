package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.service.AdoptionService;
import com.vetclinic.adoption.service.ApprovalResult;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.common.web.EnumLabels;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Adoption listings in the vet panel: status buttons and decisions on applications. */
@Controller
@RequestMapping("/vet/adoptions")
public class AdoptionController {

    private static final String FORM_VIEW = "vet/adoptions/form";

    private final AdoptionService adoptionService;

    public AdoptionController(AdoptionService adoptionService) {
        this.adoptionService = adoptionService;
    }

    @GetMapping
    public String list(@RequestParam(required = false) ListingStatus status, Model model) {
        model.addAttribute("listings", adoptionService.list(status));
        model.addAttribute("statusOptions", EnumLabels.options(ListingStatus.class));
        model.addAttribute("selectedStatus", status == null ? "" : status.name());
        return "vet/adoptions/list";
    }

    @GetMapping("/new")
    public String newForm(@RequestParam Long petId, Model model, RedirectAttributes redirectAttributes) {
        try {
            model.addAttribute("listingForm", new ListingForm());
            return showNewForm(model, petId);
        } catch (AdoptionRuleException e) {
            return backTo("/vet/pets/" + petId, e, redirectAttributes);
        }
    }

    @PostMapping("/new")
    public String create(@RequestParam Long petId, @Valid @ModelAttribute("listingForm") ListingForm form,
                         BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        try {
            if (bindingResult.hasErrors()) {
                return showNewForm(model, petId);
            }
            Long id = adoptionService.create(petId, form);
            redirectAttributes.addFlashAttribute("successMessage", "Listing created as a draft.");
            return "redirect:/vet/adoptions/" + id;
        } catch (AdoptionRuleException e) {
            return backTo("/vet/pets/" + petId, e, redirectAttributes);
        }
    }

    @GetMapping("/{id:\\d{1,18}}")
    public String detail(@PathVariable Long id, Model model) {
        model.addAttribute("listing", adoptionService.getDetails(id));
        return "vet/adoptions/detail";
    }

    @GetMapping("/{id:\\d{1,18}}/edit")
    public String editForm(@PathVariable Long id, Model model, RedirectAttributes redirectAttributes) {
        try {
            model.addAttribute("listingForm", adoptionService.getForm(id));
            model.addAttribute("listingId", id);
            return FORM_VIEW;
        } catch (AdoptionRuleException e) {
            return backTo("/vet/adoptions/" + id, e, redirectAttributes);
        }
    }

    @PostMapping("/{id:\\d{1,18}}/edit")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("listingForm") ListingForm form,
                         BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        try {
            if (bindingResult.hasErrors()) {
                adoptionService.getForm(id); // an invalid form must not hide "not found" or "not editable"
                model.addAttribute("listingId", id);
                return FORM_VIEW;
            }
            adoptionService.update(id, form);
            redirectAttributes.addFlashAttribute("successMessage", "Listing updated.");
            return "redirect:/vet/adoptions/" + id;
        } catch (AdoptionRuleException e) {
            return backTo("/vet/adoptions/" + id, e, redirectAttributes);
        }
    }

    /** Status buttons: publish, reserve, release, close, reopen. */
    @PostMapping("/{id:\\d{1,18}}/{action:[a-z]+}")
    public String transition(@PathVariable Long id, @PathVariable String action,
                             RedirectAttributes redirectAttributes) {
        ListingAction listingAction = ListingAction.fromPath(action)
                .orElseThrow(() -> new NotFoundException("Unknown listing action"));
        try {
            ListingStatus status = adoptionService.transition(id, listingAction);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Listing status changed to " + EnumLabels.of(status) + ".");
            return "redirect:/vet/adoptions/" + id;
        } catch (AdoptionRuleException e) {
            return backTo("/vet/adoptions/" + id, e, redirectAttributes);
        }
    }

    @PostMapping("/{id:\\d{1,18}}/applications/{applicationId:\\d{1,18}}/approve")
    public String approve(@PathVariable Long id, @PathVariable Long applicationId,
                          RedirectAttributes redirectAttributes) {
        try {
            ApprovalResult result = adoptionService.approve(id, applicationId);
            redirectAttributes.addFlashAttribute("successMessage",
                    result.petName() + " was transferred to " + result.ownerName() + ".");
            return "redirect:/vet/owners/" + result.ownerId();
        } catch (AdoptionRuleException e) {
            return backTo("/vet/adoptions/" + id, e, redirectAttributes);
        }
    }

    @PostMapping("/{id:\\d{1,18}}/applications/{applicationId:\\d{1,18}}/reject")
    public String reject(@PathVariable Long id, @PathVariable Long applicationId,
                         RedirectAttributes redirectAttributes) {
        try {
            adoptionService.reject(id, applicationId);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Application rejected. The applicant will be notified.");
        } catch (AdoptionRuleException e) {
            redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/vet/adoptions/" + id + "#applications";
    }

    private String showNewForm(Model model, Long petId) {
        model.addAttribute("petName", adoptionService.requireListablePetName(petId));
        model.addAttribute("petId", petId);
        return FORM_VIEW;
    }

    private static String backTo(String path, AdoptionRuleException e, RedirectAttributes redirectAttributes) {
        redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
        return "redirect:" + path;
    }
}
