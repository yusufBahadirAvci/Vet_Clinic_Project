package com.vetclinic.vaccination.web;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.auth.AppUserPrincipal;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccinationRepository;
import com.vetclinic.vaccination.repository.VaccineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full stack: what the vet records appears on the owner's vaccination card. Rolled back after each test. */
@AutoConfigureMockMvc
@Transactional
class VaccinationControllerIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private VaccineRepository vaccineRepository;
    @Autowired
    private VaccinationRepository vaccinationRepository;
    @Autowired
    private Clock clock;

    private LocalDate today;
    private User vet;
    private User owner;
    private Pet max;
    private Pet luna;
    private Vaccine rabies;
    private Vaccine dogCombo;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(clock);
        vet = userRepository.save(vet("Dr. Vaccine", "vet@vaccination.test"));
        owner = userRepository.save(owner("Ayşe Demir", "owner@vaccination.test"));
        max = petRepository.save(pet("Max", Species.DOG, owner));
        luna = petRepository.save(pet("Luna", Species.CAT, owner));
        rabies = vaccineRepository.save(vaccine("IT Rabies", null));
        dogCombo = vaccineRepository.save(vaccine("IT Dog Combo", Species.DOG));
        vaccineRepository.saveAndFlush(vaccine("IT Cat Combo", Species.CAT));
    }

    @Test
    void vetAddsAVaccinationAndTheOwnerSeesIt() throws Exception {
        String ownerCard = "/my/pets/" + max.getId();
        mockMvc.perform(get(ownerCard).with(asOwner()))
                .andExpect(content().string(not(containsString("IT Rabies"))));

        add(max, rabies, today);

        Vaccination saved = only(max);
        assertThat(saved.getNextDueDate()).isEqualTo(today.plusDays(365));
        assertThat(saved.getVet().getId()).isEqualTo(vet.getId());
        mockMvc.perform(get(ownerCard).with(asOwner()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("IT Rabies")))
                .andExpect(content().string(containsString("Dr. Vaccine")))
                .andExpect(content().string(containsString("LOT-IT")))
                .andExpect(content().string(containsString("Up to date")));
        mockMvc.perform(get("/vet/pets/" + max.getId()).with(asVet()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/vet/vaccinations/" + saved.getId() + "/edit")))
                .andExpect(content().string(containsString("Up to date")));
    }

    @Test
    void editAndDeleteAreVisibleToTheOwnerToo() throws Exception {
        add(max, rabies, today.minusDays(400));
        Long id = only(max).getId();
        mockMvc.perform(get("/vet/vaccinations/upcoming").with(asVet()))
                .andExpect(content().string(containsString("owner@vaccination.test")))
                .andExpect(content().string(containsString("Overdue")));

        mockMvc.perform(post("/vet/vaccinations/" + id + "/edit").with(asVet()).with(csrf())
                        .param("vaccineId", rabies.getId().toString()).param("administeredAt", today.toString())
                        .param("nextDueDate", "").param("lotNumber", "LOT-EDITED"))
                .andExpect(redirectedUrl("/vet/pets/" + max.getId()));
        vaccinationRepository.flush();
        mockMvc.perform(get("/my/pets/" + max.getId()).with(asOwner()))
                .andExpect(content().string(containsString("LOT-EDITED")))
                .andExpect(content().string(not(containsString("Overdue</span>"))));
        mockMvc.perform(get("/vet/vaccinations/upcoming").with(asVet()))
                .andExpect(content().string(not(containsString("owner@vaccination.test"))));

        mockMvc.perform(get("/vet/vaccinations/" + id + "/delete").with(asVet())).andExpect(status().isOk());
        assertThat(vaccinationRepository.existsById(id)).isTrue();
        mockMvc.perform(post("/vet/vaccinations/" + id + "/delete").with(asVet()).with(csrf()))
                .andExpect(redirectedUrl("/vet/pets/" + max.getId()));
        mockMvc.perform(get("/my/pets/" + max.getId()).with(asOwner()))
                .andExpect(content().string(not(containsString("LOT-EDITED"))));
    }

    @Test
    void theFormOffersOnlyVaccinesForTheSpeciesAndTheServerChecksIt() throws Exception {
        mockMvc.perform(get("/vet/pets/" + luna.getId()).with(asVet()))
                .andExpect(content().string(containsString("IT Cat Combo")))
                .andExpect(content().string(containsString("IT Rabies")))
                .andExpect(content().string(not(containsString("IT Dog Combo"))))
                .andExpect(content().string(containsString("value=\"" + today + "\"")));

        mockMvc.perform(post("/vet/pets/" + luna.getId() + "/vaccinations").with(asVet()).with(csrf())
                        .param("vaccineId", dogCombo.getId().toString()).param("administeredAt", today.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("vaccinationForm", "vaccineId"));
        assertThat(vaccinationRepository.findAllByPetIdOrderByAdministeredAtDesc(luna.getId())).isEmpty();
    }

    @Test
    void duplicateVaccineNameIsAFieldErrorIgnoringCase() throws Exception {
        mockMvc.perform(post("/vet/vaccines/new").with(asVet()).with(csrf()).param("name", " it rabies "))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("vaccineForm", "name"));
        mockMvc.perform(post("/vet/vaccines/new").with(asVet()).with(csrf()).param("name", "IT New"))
                .andExpect(redirectedUrl("/vet/vaccines"));
        mockMvc.perform(get("/vet/vaccines").with(asVet()))
                .andExpect(content().string(containsString("IT New")));
    }

    @Test
    void ownerCannotUseTheVetPages() throws Exception {
        mockMvc.perform(get("/vet/vaccines").with(asOwner())).andExpect(status().isForbidden());
        mockMvc.perform(get("/vet/vaccinations/upcoming").with(asOwner())).andExpect(status().isForbidden());
    }

    private void add(Pet pet, Vaccine vaccine, LocalDate administeredAt) throws Exception {
        mockMvc.perform(post("/vet/pets/" + pet.getId() + "/vaccinations").with(asVet()).with(csrf())
                        .param("vaccineId", vaccine.getId().toString())
                        .param("administeredAt", administeredAt.toString())
                        .param("nextDueDate", "").param("lotNumber", "LOT-IT"))
                .andExpect(redirectedUrl("/vet/pets/" + pet.getId()));
    }

    private Vaccination only(Pet pet) {
        List<Vaccination> records = vaccinationRepository.findAllByPetIdOrderByAdministeredAtDesc(pet.getId());
        assertThat(records).hasSize(1);
        return records.getFirst();
    }

    private RequestPostProcessor asVet() {
        return user(AppUserPrincipal.from(vet));
    }

    private RequestPostProcessor asOwner() {
        return user(AppUserPrincipal.from(owner));
    }
}
