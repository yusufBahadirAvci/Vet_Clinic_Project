package com.vetclinic.common.web;

import com.vetclinic.adoption.service.PublicAdoptionService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    private final PublicAdoptionService publicAdoptionService;

    public HomeController(PublicAdoptionService publicAdoptionService) {
        this.publicAdoptionService = publicAdoptionService;
    }

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("latestListings", publicAdoptionService.latest());
        return "index";
    }

    @GetMapping("/privacy")
    public String privacy() {
        return "privacy";
    }
}
