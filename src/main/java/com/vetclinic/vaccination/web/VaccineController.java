package com.vetclinic.vaccination.web;

import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.vaccination.service.VaccineService;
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

import java.util.Map;

/** Vaccine catalog in the vet panel. Ids are limited to digits, so any other value ends as the 404 page. */
@Controller
@RequestMapping("/vet/vaccines")
public class VaccineController {

    private static final String FORM_VIEW = "vet/vaccines/form";
    private static final String REDIRECT_LIST = "redirect:/vet/vaccines";

    private final VaccineService vaccineService;

    public VaccineController(VaccineService vaccineService) {
        this.vaccineService = vaccineService;
    }

    @ModelAttribute("speciesOptions")
    public Map<String, String> speciesOptions() {
        return EnumLabels.options(Species.class);
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("vaccines", vaccineService.list());
        return "vet/vaccines/list";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        model.addAttribute("vaccineForm", new VaccineForm());
        return FORM_VIEW;
    }

    @PostMapping("/new")
    public String create(@Valid @ModelAttribute("vaccineForm") VaccineForm form, BindingResult bindingResult,
                         RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return FORM_VIEW;
        }
        try {
            vaccineService.create(form);
            redirectAttributes.addFlashAttribute("successMessage", "Vaccine added.");
            return REDIRECT_LIST;
        } catch (FieldValidationException e) {
            e.applyTo(bindingResult);
            return FORM_VIEW;
        }
    }

    @GetMapping("/{id:\\d{1,18}}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        model.addAttribute("vaccineForm", vaccineService.getForm(id));
        model.addAttribute("vaccineId", id);
        return FORM_VIEW;
    }

    @PostMapping("/{id:\\d{1,18}}/edit")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("vaccineForm") VaccineForm form,
                         BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        model.addAttribute("vaccineId", id);
        if (bindingResult.hasErrors()) {
            return FORM_VIEW;
        }
        try {
            vaccineService.update(id, form);
            redirectAttributes.addFlashAttribute("successMessage", "Vaccine updated.");
            return REDIRECT_LIST;
        } catch (FieldValidationException e) {
            e.applyTo(bindingResult);
            return FORM_VIEW;
        }
    }
}
