package com.vetclinic.auth.web;

import com.vetclinic.auth.OtpRateLimiter;
import com.vetclinic.auth.OtpService;
import com.vetclinic.auth.SessionLoginService;
import com.vetclinic.auth.VerifyResult;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.common.ContactType;
import com.vetclinic.common.InvalidContactException;
import com.vetclinic.common.LogMasker;
import com.vetclinic.user.domain.Role;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Passwordless login: request a one-time code, then verify it. */
@Controller
public class LoginController {

    static final String INVALID_CONTACT_MESSAGE = "Enter a valid e-mail address or mobile number";
    static final String INVALID_CODE_MESSAGE = "The code is invalid or has expired";
    static final String LOCKED_MESSAGE = "Too many failed attempts, please request a new code";
    static final String CODE_SENT_MESSAGE = "If your details are registered, a verification code has been sent.";

    static final String SESSION_CONTACT = "otpContact";

    private final OtpService otpService;
    private final OtpRateLimiter otpRateLimiter;
    private final SessionLoginService sessionLoginService;
    private final ContactNormalizer contactNormalizer;

    public LoginController(OtpService otpService, OtpRateLimiter otpRateLimiter,
                           SessionLoginService sessionLoginService, ContactNormalizer contactNormalizer) {
        this.otpService = otpService;
        this.otpRateLimiter = otpRateLimiter;
        this.sessionLoginService = sessionLoginService;
        this.contactNormalizer = contactNormalizer;
    }

    @GetMapping("/login")
    public String loginPage(Model model) {
        model.addAttribute("loginForm", new LoginForm());
        return "login";
    }

    @PostMapping("/login")
    public String requestCode(@Valid LoginForm loginForm, BindingResult bindingResult, HttpSession session,
                              HttpServletRequest request, Model model, RedirectAttributes redirectAttributes) {
        OtpRateLimiter.Decision fromAddress = otpRateLimiter.tryAcquireCodeRequestFromAddress(clientAddress(request));
        if (!fromAddress.allowed()) {
            model.addAttribute("errorMessage", fromAddress.message());
            return "login";
        }
        if (bindingResult.hasErrors()) {
            return "login";
        }
        String contact;
        try {
            contact = contactNormalizer.normalize(loginForm.getContact());
        } catch (InvalidContactException e) {
            bindingResult.rejectValue("contact", "invalid", INVALID_CONTACT_MESSAGE);
            return "login";
        }
        session.setAttribute(SESSION_CONTACT, contact);
        return requestCodeFor(contact, redirectAttributes);
    }

    @GetMapping("/login/verify")
    public String verifyPage(HttpSession session, Model model) {
        String contact = (String) session.getAttribute(SESSION_CONTACT);
        if (contact == null) {
            return "redirect:/login";
        }
        return verifyView(contact, new VerifyForm(), model);
    }

    @PostMapping("/login/verify")
    public String verify(@Valid VerifyForm verifyForm, BindingResult bindingResult, HttpSession session,
                         HttpServletRequest request, HttpServletResponse response, Model model) {
        String contact = (String) session.getAttribute(SESSION_CONTACT);
        OtpRateLimiter.Decision fromAddress = otpRateLimiter.tryAcquireVerifyFromAddress(clientAddress(request));
        if (contact == null) {
            return "redirect:/login";
        }
        if (!fromAddress.allowed()) {
            model.addAttribute("errorMessage", fromAddress.message());
            return verifyView(contact, new VerifyForm(), model);
        }
        if (bindingResult.hasErrors()) {
            return verifyView(contact, verifyForm, model);
        }

        // The attempt is taken before the code is looked at, for known and unknown contacts alike.
        OtpRateLimiter.Attempt attempt = otpRateLimiter.reserveVerifyAttempt(contact);
        if (!attempt.allowed()) {
            model.addAttribute("errorMessage", LOCKED_MESSAGE);
            return verifyView(contact, new VerifyForm(), model);
        }

        VerifyResult result = otpService.verifyCode(contact, verifyForm.getCode());
        if (result.isSuccess()) {
            otpRateLimiter.clearFailedAttempts(contact);
            session.removeAttribute(SESSION_CONTACT);
            sessionLoginService.loginAs(result.user(), request, response);
            return result.user().getRole() == Role.VET ? "redirect:/vet" : "redirect:/my/pets";
        }
        // The message depends only on the limiter's count, never on whether the contact has an account.
        model.addAttribute("errorMessage", attempt.lastAttempt() ? LOCKED_MESSAGE : INVALID_CODE_MESSAGE);
        return verifyView(contact, new VerifyForm(), model);
    }

    @PostMapping("/login/resend")
    public String resend(HttpSession session, HttpServletRequest request, RedirectAttributes redirectAttributes) {
        String contact = (String) session.getAttribute(SESSION_CONTACT);
        OtpRateLimiter.Decision fromAddress = otpRateLimiter.tryAcquireCodeRequestFromAddress(clientAddress(request));
        if (contact == null) {
            return "redirect:/login";
        }
        if (!fromAddress.allowed()) {
            redirectAttributes.addFlashAttribute("errorMessage", fromAddress.message());
            return "redirect:/login/verify";
        }
        return requestCodeFor(contact, redirectAttributes);
    }

    /**
     * Applies the contact limit, then sends the code. The limiter does not know whether the contact has an
     * account, so a contact without one gets exactly the same answers as a registered one.
     */
    private String requestCodeFor(String contact, RedirectAttributes redirectAttributes) {
        OtpRateLimiter.Decision decision = otpRateLimiter.tryAcquire(contact);
        if (decision.allowed()) {
            otpService.requestCode(contact);
            redirectAttributes.addFlashAttribute("successMessage", CODE_SENT_MESSAGE);
        } else {
            redirectAttributes.addFlashAttribute("errorMessage", decision.message());
        }
        return "redirect:/login/verify";
    }

    /** The address of the TCP connection. Forwarding headers are not trusted: a client can write anything in them. */
    private static String clientAddress(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        return address == null ? "unknown" : address;
    }

    private String verifyView(String contact, VerifyForm form, Model model) {
        model.addAttribute("verifyForm", form);
        model.addAttribute("maskedContact", mask(contact));
        // Every render of this page needs the countdown, otherwise "Send a new code" becomes active too early.
        model.addAttribute("resendWaitSeconds", otpRateLimiter.check(contact).waitSeconds());
        return "login-verify";
    }

    private String mask(String contact) {
        return contactNormalizer.detectType(contact) == ContactType.EMAIL
                ? LogMasker.maskEmail(contact)
                : LogMasker.maskPhone(contact);
    }
}
