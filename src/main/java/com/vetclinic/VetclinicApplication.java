package com.vetclinic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/*
 * Users log in only with a one-time code (SessionLoginService); there is no username/password login.
 * Spring Boot's default in-memory user ("Using generated security password" in the log) is therefore not needed.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class VetclinicApplication {

	public static void main(String[] args) {
		SpringApplication.run(VetclinicApplication.class, args);
	}

}
