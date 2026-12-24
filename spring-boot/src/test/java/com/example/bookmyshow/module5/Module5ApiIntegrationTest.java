package com.example.bookmyshow.module5;

import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.example.bookmyshow.module5.dto.RedemptionRequest;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionType;
import com.example.bookmyshow.module5.model.LoyaltyAccount;
import com.example.bookmyshow.module5.model.LoyaltyTransaction;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.AuditLogRepository;
import com.example.bookmyshow.module5.repository.LoyaltyAccountRepository;
import com.example.bookmyshow.module5.repository.LoyaltyTransactionRepository;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.example.bookmyshow.module5.service.LoyaltyService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 5 MockMvc integration tests running the real Spring context: Spring Security filter chains, JWT,
 * H2 persistence and the real Module 4 checkout calling Module 5 through the shared contract.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bmsdb_module5;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "bms.module5.jwt.secret=integration-test-only-secret-at-least-32-bytes-long",
        "bms.module5.bootstrap-admin.email=admin@module5.test",
        "bms.module5.bootstrap-admin.password=AdminPass123",
        // Loyalty points follow the booking total, so use Module 2's fixed seat prices (RM28 premium) here.
        "bms.hall.dynamic-pricing-enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Module5ApiIntegrationTest {

    private static final String BASE = "/api/v1/module5";
    private static final String PASSWORD = "Customer123";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserAccountRepository userAccountRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;
    @Autowired
    private List<AuthLoyaltyService> authLoyaltyServices;
    @Autowired
    private LoyaltyAccountRepository loyaltyAccountRepository;
    @Autowired
    private LoyaltyTransactionRepository loyaltyTransactionRepository;
    @Autowired
    private LoyaltyService loyaltyService;
    @Autowired
    private JwtEncoder jwtEncoder;
    @Autowired
    private PlatformTransactionManager transactionManager;

    // ---------------------------------------------------------------- helpers

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@module5.test";
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private int register(String email) throws Exception {
        MvcResult res = mockMvc.perform(post(BASE + "/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Test Customer", "email", email, "password", PASSWORD, "age", 24))))
                .andExpect(status().isCreated())
                .andReturn();
        return json(res).get("userId").asInt();
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post(BASE + "/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return json(res).get("accessToken").asText();
    }

    private String adminToken() throws Exception {
        return login("admin@module5.test", "AdminPass123");
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder builder, String token) {
        return builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private JsonNode book(int userId, int showId, List<String> seats, int pointsToRedeem, String paymentDetails,
                          int expectedStatus) throws Exception {
        MvcResult hold = mockMvc.perform(post("/api/v1/module4/holds").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userId", userId, "showId", showId, "seatNumbers", seats))))
                .andExpect(status().isCreated())
                .andReturn();
        String holdToken = json(hold).get("holdToken").asText();
        MvcResult checkout = mockMvc.perform(post("/api/v1/module4/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "holdToken", holdToken, "paymentMethod", "CARD",
                                "paymentDetails", paymentDetails, "pointsToRedeem", pointsToRedeem))))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return json(checkout);
    }

    private int balance(String token) throws Exception {
        return json(mockMvc.perform(auth(get(BASE + "/loyalty/balance"), token))
                .andExpect(status().isOk()).andReturn()).get("pointsBalance").asInt();
    }

    // ---------------------------------------------------------------- UC5.1

    @Test
    void register_returnsCustomerWithoutSecrets_andIgnoresRequestedAdminRole() throws Exception {
        String email = uniqueEmail("reg");
        mockMvc.perform(post(BASE + "/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Sneaky User", "email", email, "password", PASSWORD, "role", "ADMIN"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        UserAccount stored = userAccountRepository.findByEmail(email).orElseThrow();
        assertThat(stored.getPasswordHash()).startsWith("$2a$").doesNotContain(PASSWORD);
    }

    @Test
    void register_duplicateEmail_returns409_andInvalidInput_returns400() throws Exception {
        String email = uniqueEmail("dup");
        register(email);

        mockMvc.perform(post(BASE + "/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Again", "email", email.toUpperCase(), "password", PASSWORD))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_REGISTERED"));

        mockMvc.perform(post(BASE + "/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Weak", "email", uniqueEmail("weak"), "password", "password"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        mockMvc.perform(post(BASE + "/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Bad Email", "email", "not-an-email", "password", PASSWORD))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void login_wrongPassword_returns401_andValidLoginReachesProtectedEndpoint() throws Exception {
        String email = uniqueEmail("login");
        int userId = register(email);

        mockMvc.perform(post(BASE + "/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Wrong1234"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));

        String token = login(email, PASSWORD);
        mockMvc.perform(auth(get(BASE + "/users/me"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    // ---------------------------------------------------------------- UC5.2

    @Test
    void protectedEndpoints_withoutOrWithInvalidToken_return401() throws Exception {
        mockMvc.perform(get(BASE + "/loyalty/balance"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mockMvc.perform(auth(get(BASE + "/users/me"), "not.a.valid-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customer_cannotPerformStaffOrAdminOperations_orReadOtherAccounts() throws Exception {
        int otherId = register(uniqueEmail("other"));
        String email = uniqueEmail("cust");
        register(email);
        String token = login(email, PASSWORD);

        mockMvc.perform(auth(get(BASE + "/users"), token)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        mockMvc.perform(auth(put(BASE + "/users/" + otherId + "/role"), token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(auth(patch(BASE + "/users/" + otherId + "/deactivate"), token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(auth(get(BASE + "/users/" + otherId), token)).andExpect(status().isForbidden());
        mockMvc.perform(auth(get(BASE + "/loyalty/balance").param("userId", String.valueOf(otherId)), token))
                .andExpect(status().isForbidden());
        mockMvc.perform(auth(post(BASE + "/loyalty/accrue"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + otherId + ",\"bookingReference\":\"BMS-X\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void admin_promotesToStaff_staffCanListButNotAssignRoles() throws Exception {
        String admin = adminToken();
        String staffEmail = uniqueEmail("staff");
        int staffId = register(staffEmail);

        mockMvc.perform(auth(put(BASE + "/users/" + staffId + "/role"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"CINEMA_STAFF\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CINEMA_STAFF"));

        String staff = login(staffEmail, PASSWORD);
        mockMvc.perform(auth(get(BASE + "/users"), staff)).andExpect(status().isOk());
        mockMvc.perform(auth(put(BASE + "/users/" + staffId + "/role"), staff)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(auth(put(BASE + "/users/" + staffId + "/role"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"SUPERUSER\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- UC5.5

    @Test
    void deactivation_blocksLoginAndRevokesExistingToken_reactivationRestores_andIsAudited() throws Exception {
        String admin = adminToken();
        String email = uniqueEmail("deact");
        int userId = register(email);
        String customerToken = login(email, PASSWORD);

        mockMvc.perform(auth(patch(BASE + "/users/" + userId + "/deactivate"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Suspected fraud\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post(BASE + "/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DEACTIVATED"));
        mockMvc.perform(auth(get(BASE + "/users/me"), customerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DEACTIVATED"));
        mockMvc.perform(auth(patch(BASE + "/users/" + userId + "/deactivate"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"again\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ALREADY_INACTIVE"));

        mockMvc.perform(auth(patch(BASE + "/users/" + userId + "/reactivate"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Cleared\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
        login(email, PASSWORD);

        mockMvc.perform(auth(get(BASE + "/users/" + userId + "/audit-logs"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].action", hasItems("ACCOUNT_REGISTERED", "ACCOUNT_DEACTIVATED",
                        "LOGIN_BLOCKED_INACTIVE", "ACCOUNT_REACTIVATED", "LOGIN_SUCCEEDED")))
                .andExpect(jsonPath("$[*].details", hasItem("Suspected fraud")));
        assertThat(userAccountRepository.findById(userId)).isPresent();
        assertThat(auditLogRepository.findByTargetUserIdOrderByCreatedAtDescIdDesc(userId)).isNotEmpty();
    }

    @Test
    void deactivation_requiresReason() throws Exception {
        int userId = register(uniqueEmail("noreason"));
        mockMvc.perform(auth(patch(BASE + "/users/" + userId + "/deactivate"), adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
    }

    // ---------------------------------------------------------------- UC5.3 / UC5.4 with real Module 4

    @Test
    void module4Checkout_accruesOnce_redeemsAfterPayment_andCustomerRedemptionIsIdempotent() throws Exception {
        assertThat(authLoyaltyServices).hasSize(1);
        String email = uniqueEmail("loyal");
        int userId = register(email);
        String token = login(email, PASSWORD);

        // 4 Premium seats at RM28 = RM112 -> 112 points, accrued after the booking commits.
        JsonNode booking = book(userId, 1, List.of("2A", "2B", "2C", "2D"), 0, "4242-4242", 201);
        String bookingRef = booking.get("bookingReference").asText();
        assertThat(balance(token)).isEqualTo(112);
        mockMvc.perform(auth(get(BASE + "/loyalty/history"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").value("EARN"))
                .andExpect(jsonPath("$[0].reference").value(bookingRef))
                .andExpect(jsonPath("$[0].points").value(112));

        // Staff cannot accrue the same booking a second time.
        mockMvc.perform(auth(post(BASE + "/loyalty/accrue"), adminToken()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + userId + ",\"bookingReference\":\"" + bookingRef + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("POINTS_ALREADY_ACCRUED"));

        // Declined payment with points requested: Module 4 rejects payment before redeeming, so no points move.
        book(userId, 1, List.of("1A"), 100, "VISA-0000", 402);
        assertThat(balance(token)).isEqualTo(112);

        // Asking for more points than the balance fails without deducting anything.
        JsonNode tooMany = book(userId, 1, List.of("1B"), 200, "4242-4242", 400);
        assertThat(tooMany.get("errorCode").asText()).isEqualTo("LOYALTY_REDEMPTION_FAILED");
        assertThat(balance(token)).isEqualTo(112);

        // Valid redemption during checkout: 100 points = RM1.00 off RM18 -> RM17 paid, 17 points earned.
        JsonNode redeemed = book(userId, 1, List.of("1C"), 100, "4242-4242", 201);
        assertThat(redeemed.get("loyaltyDiscountAmount").decimalValue()).isEqualByComparingTo("1.00");
        assertThat(redeemed.get("totalPaid").decimalValue()).isEqualByComparingTo("17.00");
        assertThat(balance(token)).isEqualTo(112 - 100 + 17);

        // Customer redemption through the Module 5 API: insufficient (29 < 100) and idempotent retries.
        String requestId = "req-" + UUID.randomUUID();
        mockMvc.perform(auth(post(BASE + "/loyalty/redeem"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"points\":100,\"requestId\":\"" + requestId + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_POINTS"));

        book(userId, 1, List.of("2E", "2F"), 0, "4242-4242", 201); // +56 -> 85
        book(userId, 1, List.of("1D", "1E"), 0, "4242-4242", 201); // +36 -> 121
        assertThat(balance(token)).isEqualTo(121);
        mockMvc.perform(auth(post(BASE + "/loyalty/redeem"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"points\":100,\"requestId\":\"" + requestId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.discountAmount").value(1.00))
                .andExpect(jsonPath("$.remainingBalance").value(21));
        mockMvc.perform(auth(post(BASE + "/loyalty/redeem"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"points\":100,\"requestId\":\"" + requestId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_REDEMPTION"));
        assertThat(balance(token)).isEqualTo(21);

        mockMvc.perform(auth(get(BASE + "/loyalty/membership"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("BRONZE"))
                .andExpect(jsonPath("$.lifetimePoints").value(221))
                .andExpect(jsonPath("$.nextTier").value("SILVER"))
                .andExpect(jsonPath("$.pointsToNextTier").value(279))
                .andExpect(jsonPath("$.policy.silverThreshold").value(500));
    }

    @Test
    void cancellation_doesNotClawBackAccruedPoints() throws Exception {
        String email = uniqueEmail("cancel");
        int userId = register(email);
        String token = login(email, PASSWORD);

        String ref = book(userId, 2, List.of("2A"), 0, "4242-4242", 201).get("bookingReference").asText();
        assertThat(balance(token)).isEqualTo(28);

        mockMvc.perform(post("/api/v1/module4/bookings/" + ref + "/cancel"))
                .andExpect(status().isOk());
        assertThat(balance(token)).isEqualTo(28);
    }

    @Test
    void invalidRedemptionPayload_returns400() throws Exception {
        String email = uniqueEmail("badredeem");
        register(email);
        String token = login(email, PASSWORD);

        mockMvc.perform(auth(post(BASE + "/loyalty/redeem"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"points\":-5,\"requestId\":\"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
        mockMvc.perform(auth(get(BASE + "/loyalty/redeem/preview").param("points", "150"), token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REDEMPTION_POINTS"));
    }

    @Test
    void missingRequiredQueryParameter_returnsModule5ErrorShape() throws Exception {
        String email = uniqueEmail("noparam");
        register(email);
        mockMvc.perform(auth(get(BASE + "/loyalty/redeem/preview"), login(email, PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
    }

    // ---------------------------------------------------------------- JWT edge cases

    private String signedToken(String subject, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("bookmyshow-module5")
                .subject(subject)
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("role", "ADMIN")
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    @Test
    void expiredToken_orTokenForUnknownUser_returns401() throws Exception {
        int userId = register(uniqueEmail("expired"));
        Instant now = Instant.now();

        // Correctly signed by the real key and issuer, but expired well beyond the default 60 s clock skew.
        String expired = signedToken(String.valueOf(userId), now.minusSeconds(7200), now.minusSeconds(3600));
        mockMvc.perform(auth(get(BASE + "/users/me"), expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String unknownUser = signedToken("999999", now, now.plusSeconds(600));
        mockMvc.perform(auth(get(BASE + "/users/me"), unknownUser))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void admin_cannotChangeOwnRole_orDeactivateSelf() throws Exception {
        String admin = adminToken();
        int adminId = json(mockMvc.perform(auth(get(BASE + "/users/me"), admin))
                .andExpect(status().isOk()).andReturn()).get("userId").asInt();

        mockMvc.perform(auth(put(BASE + "/users/" + adminId + "/role"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"CUSTOMER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SELF_ROLE_CHANGE"));
        mockMvc.perform(auth(patch(BASE + "/users/" + adminId + "/deactivate"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SELF_DEACTIVATION"));
        mockMvc.perform(auth(get(BASE + "/users/me"), admin))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.active").value(true));
    }

    // ---------------------------------------------------------------- loyalty consistency

    private void setBalance(int userId, int points) {
        LoyaltyAccount account = loyaltyAccountRepository.findByUserId(userId).orElseThrow();
        account.setPointsBalance(points);
        loyaltyAccountRepository.save(account);
    }

    private long redeemEntries(int userId) {
        return loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .filter(tx -> tx.getType() == LoyaltyTransactionType.REDEEM)
                .count();
    }

    @Test
    void sameAmountBookings_eachAccrueExactlyOnce() throws Exception {
        String email = uniqueEmail("sameamt");
        int userId = register(email);
        String token = login(email, PASSWORD);

        String first = book(userId, 2, List.of("2B"), 0, "4242-4242", 201).get("bookingReference").asText();
        String second = book(userId, 2, List.of("2C"), 0, "4242-4242", 201).get("bookingReference").asText();

        assertThat(balance(token)).isEqualTo(56);
        assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId))
                .extracting(LoyaltyTransaction::getReference)
                .containsExactlyInAnyOrder(first, second);
    }

    @Test
    void checkoutWithoutPointsField_defaultsToZeroAndDeductsNothing() throws Exception {
        String email = uniqueEmail("nopoints");
        int userId = register(email);
        setBalance(userId, 500);

        String holdToken = json(mockMvc.perform(post("/api/v1/module4/holds").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userId", userId, "showId", 2, "seatNumbers", List.of("1A")))))
                .andExpect(status().isCreated()).andReturn()).get("holdToken").asText();
        mockMvc.perform(post("/api/v1/module4/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "holdToken", holdToken, "paymentMethod", "CARD", "paymentDetails", "4242-4242"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(0));

        assertThat(redeemEntries(userId)).isZero();
        assertThat(balance(login(email, PASSWORD))).isEqualTo(500 + 18);
    }

    @Test
    void redemption_isRolledBackWhenTheCallersTransactionFails() throws Exception {
        int userId = register(uniqueEmail("rollback"));
        setBalance(userId, 500);
        AuthLoyaltyService m5 = authLoyaltyServices.get(0);

        // Module 4 calls redeemPointsForDiscount inside its checkout transaction; a later failure must undo it.
        TransactionTemplate checkoutTx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> checkoutTx.executeWithoutResult(status -> {
            assertThat(m5.redeemPointsForDiscount(userId, 200)).isEqualByComparingTo("2.00");
            throw new IllegalStateException("simulated checkout failure after redemption");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(500);
        assertThat(redeemEntries(userId)).isZero();
    }

    /** Runs the same redemption call from two threads at once and returns how many succeeded. */
    private int raceRedemptions(int userId, String requestIdA, String requestIdB) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (String requestId : List.of(requestIdA, requestIdB)) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        loyaltyService.redeemForCustomer(userId, new RedemptionRequest(100, requestId));
                        return true;
                    } catch (RuntimeException ex) {
                        // The loser may see INSUFFICIENT_POINTS, DUPLICATE_REDEMPTION, a lock timeout, a unique-key
                        // clash or a version conflict at commit, depending on timing. The final balance and ledger
                        // assertions are what prove consistency.
                        return false;
                    }
                }));
            }
            start.countDown();
            int succeeded = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }
            return succeeded;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentRedemptions_neverOverdrawTheBalance() throws Exception {
        int userId = register(uniqueEmail("race"));
        setBalance(userId, 100);

        assertThat(raceRedemptions(userId, "race-request-a1", "race-request-b2")).isEqualTo(1);
        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isZero();
        assertThat(redeemEntries(userId)).isEqualTo(1);
    }

    @Test
    void concurrentRetriesOfOneRequest_deductOnlyOnce() throws Exception {
        int userId = register(uniqueEmail("retry"));
        setBalance(userId, 1000);

        assertThat(raceRedemptions(userId, "same-retry-id1", "same-retry-id1")).isEqualTo(1);
        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(900);
        assertThat(redeemEntries(userId)).isEqualTo(1);
    }

    /**
     * Known cross-module defect (see the Module 5 review notes): Module 4 caps the loyalty discount at the amount
     * payable but still records, and lets Module 5 deduct, every requested point. With RM18 payable and 2000 points
     * (RM20) requested, 2000 points are taken for an RM18 discount. The fix belongs in Module 4's checkout and needs
     * the Module 4 owner's approval; enable this test once it lands. It accepts either valid fix: rejecting the
     * over-sized redemption without deducting, or deducting only the points the applied discount is worth.
     */
    @Test
    @Disabled("Pending Module 4 fix: discount is capped at the payable amount but all requested points are deducted")
    void checkoutRedemption_deductsOnlyThePointsActuallyApplied() throws Exception {
        String email = uniqueEmail("cap");
        int userId = register(email);
        setBalance(userId, 5000);

        // Show 3 seat 1A is a Classic seat: RM18 payable, while 2000 points are worth RM20.
        String holdToken = json(mockMvc.perform(post("/api/v1/module4/holds").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userId", userId, "showId", 3, "seatNumbers", List.of("1A")))))
                .andExpect(status().isCreated()).andReturn()).get("holdToken").asText();
        MvcResult checkout = mockMvc.perform(post("/api/v1/module4/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "holdToken", holdToken, "paymentMethod", "CARD",
                                "paymentDetails", "4242-4242", "pointsToRedeem", 2000))))
                .andReturn();
        JsonNode result = json(checkout);
        int balanceAfter = loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance();

        if (checkout.getResponse().getStatus() != 201) {
            // Fix option 1: the over-sized redemption is rejected and nothing is deducted.
            assertThat(checkout.getResponse().getStatus()).isEqualTo(400);
            assertThat(balanceAfter).isEqualTo(5000);
            return;
        }
        // Fix option 2: only the points the applied discount is worth are deducted and recorded.
        int pointsEarned = result.get("totalPaid").decimalValue().intValue(); // 1 point per RM1, accrued post-commit
        int pointsTaken = 5000 + pointsEarned - balanceAfter;
        int pointsWorthOfDiscount = result.get("loyaltyDiscountAmount").decimalValue()
                .multiply(BigDecimal.valueOf(100)).intValueExact();
        assertThat(pointsTaken).isEqualTo(pointsWorthOfDiscount);
        assertThat(result.get("pointsRedeemed").asInt()).isEqualTo(pointsTaken);
    }

    @Test
    void existingNonModule5Endpoints_remainOpenWithoutToken() throws Exception {
        mockMvc.perform(get("/api/v1/module4/shows")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['/api/v1/module5/auth/login'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/module5/loyalty/redeem'].post").exists())
                // The injected Spring Security Authentication must not appear as a client-supplied parameter.
                .andExpect(jsonPath("$.paths['/api/v1/module5/users/me'].get.parameters").doesNotExist());
    }
}
