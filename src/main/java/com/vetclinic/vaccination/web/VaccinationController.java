package com.vetclinic.vaccination.web;

import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.pet.service.PetService;
import com.vetclinic.vaccination.service.VaccinationService;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Vaccination records in the vet panel. The "Add vaccination" form is part of the pet page ({@code PetController}).
 * Ids are limited to digits, so any other value ends as the 404 page.
 */
@Controller
public class VaccinationController {

    private static final String FORM_VIEW = "vet/vaccinations/form";
    private static final String PET_VIEW = "vet/pets/detail";

    private final VaccinationService vaccinationService;
    private final PetService petService;

    public VaccinationController(VaccinationService vaccinationService, PetService petService) {
        this.vaccinationService = vaccinationService;
        this.petService = petService;
    }

    @PostMapping("/vet/pets/{petId:\\d{1,18}}/vaccinations")
    public String create(@PathVariable Long petId, @Valid @ModelAttribute("vaccinationForm") VaccinationForm form,
                         BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return showPet(petId, model);
        }
        try {
            vaccinationService.create(petId, form);
            redirectAttributes.addFlashAttribute("successMessage", "Vaccination added.");
            return redirectToPet(petId);
        } catch (FieldValidationException e) {
            e.applyTo(bindingResult);
            return showPet(petId, model);
        }
    }

    @GetMapping("/vet/vaccinations/upcoming")
    public String upcoming(Model model) {
        model.addAttribute("doses", vaccinationService.listUpcoming());
        return "vet/vaccinations/upcoming";
    }

    @GetMapping("/vet/vaccinations/{id:\\d{1,18}}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        model.addAttribute("vaccinationForm", vaccinationService.getForm(id));
        return showEditForm(id, model);
    }

    @PostMapping("/vet/vaccinations/{id:\\d{1,18}}/edit")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("vaccinationForm") VaccinationForm form,
                         BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return showEditForm(id, model);
        }
        try {
            Long petId = vaccinationService.update(id, form);
            redirectAttributes.addFlashAttribute("successMessage", "Vaccination updated.");
            return redirectToPet(petId);
        } catch (FieldValidationException e) {
            e.applyTo(bindingResult);
            return showEditForm(id, model);
        }
    }

    /** Confirmation page only; nothing is deleted by a GET. */
    @GetMapping("/vet/vaccinations/{id:\\d{1,18}}/delete")
    public String confirmDelete(@PathVariable Long id, Model model) {
        model.addAttribute("vaccination", vaccinationService.getDetails(id));
        return "vet/vaccinations/delete";
    }

    @PostMapping("/vet/vaccinations/{id:\\d{1,18}}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Long petId = vaccinationService.delete(id);
        redirectAttributes.addFlashAttribute("successMessage", "Vaccination deleted.");
        return redirectToPet(petId);
    }

    private String showPet(Long petId, Model model) {
        model.addAttribute("pet", petService.getDetails(petId));
        model.addAttribute("vaccinations", vaccinationService.getPetVaccinations(petId));
        return PET_VIEW;
    }

    private String showEditForm(Long id, Model model) {
        model.addAttribute("vaccination", vaccinationService.getDetails(id));
        model.addAttribute("vaccineOptions", vaccinationService.optionsForEdit(id));
        return FORM_VIEW;
    }

    private static String redirectToPet(Long petId) {
        return "redirect:/vet/pets/" + petId;
    }
}
