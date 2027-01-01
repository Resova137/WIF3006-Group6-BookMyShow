package com.example.bookmyshow;

import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module5.bootstrap.Module5AdminInitializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Module 5's optional admin account must not take the user ID that Module 1's demo uses. */
// The admin class is listed first because that is the start-up order that used to cause the clash.
@SpringBootTest(classes = {Module5AdminInitializer.class, BookMyShowApplication.class})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bmsdb_module1_ids;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "bms.module5.bootstrap-admin.email=admin@example.com",
        "bms.module5.bootstrap-admin.password=AdminPass123"
})
class Module1DemoUserIdTest {

    @Autowired
    private UserRepository userRepository;

    @Test
    void demoChildStaysUser3WhenTheAdminAccountIsOn() {
        assertEquals("child@example.com", userRepository.findById(3).orElseThrow().getEmail());
        assertEquals("admin@example.com", userRepository.findById(4).orElseThrow().getEmail());
    }
}
