package com.group6.bms.module5.internal;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The m5: shell commands: messages, login session and no secrets in the output. */
class Module5GogoCommandsTest extends Module5TestSupport {

    private final Module5Commands cli = new Module5Commands();
    private final StringBuilder everythingPrinted = new StringBuilder();

    private String run(Runnable command) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true));
        try {
            command.run();
        } finally {
            System.setOut(original);
        }
        everythingPrinted.append(buffer);
        return buffer.toString();
    }

    @Test
    void fullSessionWorksAndNeverPrintsSecrets() {
        cli.bindOperations(ops);
        assertTrue(run(cli::status).contains("[ONLINE]"));
        assertTrue(run(cli::whoami).contains("NOT_LOGGED_IN"));
        assertTrue(run(() -> cli.register("Aina", "aina@test.local", PASSWORD)).contains("userId=1 "));
        assertTrue(run(() -> cli.login("aina@test.local", "Wrong1234")).contains("INVALID_CREDENTIALS"));
        assertTrue(run(() -> cli.login("aina@test.local", PASSWORD)).contains("[LOGGED IN] userId=1 | role=CUSTOMER"));
        assertTrue(run(cli::users).contains("ACCESS_DENIED"));
        assertTrue(run(() -> cli.setrole(1, "ADMIN")).contains("ACCESS_DENIED"));
        String booking = addBooking(1, "600.00", "CONFIRMED");

        run(() -> cli.login(ADMIN_EMAIL, PASSWORD));
        assertTrue(run(() -> cli.accrue(1, booking)).contains("+600 | balance=600 | tier=SILVER (upgraded from BRONZE)"));
        assertTrue(run(() -> cli.deactivate(1, "Test")).contains("[DEACTIVATED]"));
        assertTrue(run(() -> cli.reactivate(1, "Test done")).contains("[REACTIVATED]"));
        assertTrue(run(() -> cli.setrole(1, "CINEMA_STAFF")).contains("now CINEMA_STAFF"));
        assertTrue(run(cli::users).contains("role=CINEMA_STAFF"));
        assertTrue(run(() -> cli.audit(1)).contains("CUSTOMER -> CINEMA_STAFF"));

        run(() -> cli.login("aina@test.local", PASSWORD));
        assertTrue(run(() -> cli.redeem(200, "request-0001")).contains("discount RM 2.00 | balance=400"));
        assertTrue(run(() -> cli.redeem(200, "request-0001")).contains("DUPLICATE_REDEMPTION"));
        assertTrue(run(cli::balance).contains("balance=400 points | worth RM 4.00"));
        assertTrue(run(cli::membership).contains("tier=SILVER"));
        assertTrue(run(cli::history).contains("REDEEM"));
        run(cli::logout);
        assertTrue(run(cli::balance).contains("NOT_LOGGED_IN"));

        String output = everythingPrinted.toString();
        for (String secret : new String[]{PASSWORD, "Wrong1234", "$2a$", "eyJ", SECRET}) {
            assertFalse(output.contains(secret), "output must not contain " + secret);
        }
    }

    @Test
    void hiddenPasswordNeedsARealConsole() {
        cli.bindOperations(ops);
        org.junit.jupiter.api.Assumptions.assumeTrue(System.console() == null, "only testable without a terminal");
        assertTrue(run(() -> cli.login(ADMIN_EMAIL)).contains("NO_CONSOLE"));
        assertTrue(run(() -> cli.register("Aina", "aina@test.local")).contains("NO_CONSOLE"));
        assertTrue(run(cli::whoami).contains("NOT_LOGGED_IN"));
    }

    @Test
    void failedLoginEndsThePreviousSession() {
        cli.bindOperations(ops);
        run(() -> cli.login(ADMIN_EMAIL, PASSWORD));
        run(() -> cli.login(ADMIN_EMAIL, "Wrong1234"));
        assertTrue(run(cli::users).contains("NOT_LOGGED_IN"));
    }

    @Test
    void commandsReportWhenModule5IsStopped() {
        cli.bindOperations(ops);
        cli.unbindOperations(ops);
        assertTrue(run(cli::balance).contains("[DEGRADED]"));
    }

    @Test
    void helpListsEveryCommand() {
        Set<String> listed = run(cli::help).lines().filter(l -> l.contains("m5:"))
                .map(l -> l.replaceAll(".*?m5:(\\w+).*", "$1")).collect(Collectors.toCollection(TreeSet::new));
        listed.add("help");
        Set<String> commands = Arrays.stream(Module5Commands.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers())).map(Method::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(commands, listed);
    }
}
