package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.service.AdoptionService;
import com.vetclinic.adoption.service.PublicAdoptionService;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.pet.domain.Gender;
import com.vetclinic.pet.domain.Species;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Public adoption pages; no login needed. */
@Controller
@RequestMapping("/adoptions")
public class PublicAdoptionController {

    private static final String DETAIL_VIEW = "adoptions/detail";

    private final PublicAdoptionService publicAdoptionService;
    private final AdoptionService adoptionService;

    public PublicAdoptionController(PublicAdoptionService publicAdoptionService, AdoptionService adoptionService) {
        this.publicAdoptionService = publicAdoptionService;
        this.adoptionService = adoptionService;
    }

    /** The BindingResult makes an invalid filter value count as "all" instead of a 400. */
    @GetMapping
    public String list(@ModelAttribute("filter") ListingFilter filter, BindingResult bindingResult, Model model) {
        model.addAttribute("listings", publicAdoptionService.search(filter));
        model.addAttribute("speciesOptions", EnumLabels.options(Species.class));
        model.addAttribute("genderOptions", EnumLabels.options(Gender.class));
        model.addAttribute("ageOptions", AgeGroup.values());
        return "adoptions/list";
    }

    @GetMapping("/{id:\\d{1,18}}")
    public String detail(@PathVariable Long id, Model model) {
        model.addAttribute("listing", publicAdoptionService.getDetails(id));
        model.addAttribute("applicationForm", new ApplicationForm());
        return DETAIL_VIEW;
    }

    @PostMapping("/{id:\\d{1,18}}/apply")
    public String apply(@PathVariable Long id, @Valid @ModelAttribute("applicationForm") ApplicationForm form,
                        BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        if (!bindingResult.hasErrors()) {
            try {
                adoptionService.apply(id, form);
                return "redirect:/adoptions/application-received";
            } catch (FieldValidationException e) {
                e.applyTo(bindingResult);
            } catch (AdoptionRuleException e) {
                redirectAttributes.addFlashAttribute("errorMessage", e.getMessage());
                return "redirect:/adoptions/" + id;
            }
        }
        model.addAttribute("listing", publicAdoptionService.getDetails(id));
        return DETAIL_VIEW;
    }

    @GetMapping("/application-received")
    public String applicationReceived() {
        return "adoptions/application-received";
    }
}
