package com.vetclinic.vaccination.web;

import com.vetclinic.vaccination.service.VaccineReminderJob;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Demo button: runs the reminder job now (access rule: /vet/** in SecurityConfig; CSRF stays on). */
@Controller
public class VaccineReminderController {

    private final VaccineReminderJob reminderJob;

    public VaccineReminderController(VaccineReminderJob reminderJob) {
        this.reminderJob = reminderJob;
    }

    @PostMapping("/vet/reminders/run")
    public String run(RedirectAttributes redirectAttributes) {
        redirectAttributes.addFlashAttribute("successMessage", reminderJob.run().summary());
        return "redirect:/vet";
    }
}
