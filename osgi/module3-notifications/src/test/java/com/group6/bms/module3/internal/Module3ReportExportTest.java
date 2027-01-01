package com.group6.bms.module3.internal;

import com.group6.bms.api.dto.BookingModels.*;
import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class Module3ReportExportTest {

    private NotificationAnalyticsServiceImpl service;
    private FakeModules.FakeBookingService m4;

    private static final LocalDate TEST_DATE =
            LocalDate.of(2027, 1, 5);

    @BeforeEach
    void setUp() throws Exception {

        service = new NotificationAnalyticsServiceImpl();
        m4 = new FakeModules.FakeBookingService();

        m4.shows = List.of(
                new ShowInfo(
                        1, 1, "Dune", 1, "Hall 1",
                        TEST_DATE.plusDays(5).atTime(20, 0),
                        48, List.of()));

        m4.bookings = List.of(
                booking("B001", "36.00", "CONFIRMED"),
                booking("B002", "28.00", "CONFIRMED"),
                booking("B003", "18.00", "CANCELLED"));

        FakeModules.inject(service, "bookingService", m4);
    }

    private CheckoutReceipt booking(
            String reference, String amount, String status) {

        BigDecimal paid = new BigDecimal(amount);

        return new CheckoutReceipt(
                reference,
                "HOLD-" + reference,
                1,
                1,
                "Dune",
                List.of("1A"),
                paid,
                "",
                BigDecimal.ZERO,
                false,
                null,
                BigDecimal.ZERO,
                0,
                BigDecimal.ZERO,
                paid,
                "CARD",
                "VISA-4242",
                "[SIMULATED / SANDBOX]",
                "QR-" + reference,
                status,
                TEST_DATE.atTime(10, 0),
                "CANCELLED".equals(status)
                        ? TEST_DATE.atTime(12, 0)
                        : null);
    }

    private String exportText(String format) {

        return new String(
                service.exportBoxOfficeReport(
                        format, null, null),
                StandardCharsets.UTF_8);
    }

    @Test
    void csvExportContainsCorrectHeadersAndMetrics() {

        String csv = exportText("CSV");

        String[] lines = csv.strip().split("\\R");

        assertEquals(2, lines.length);

        assertEquals(
                "FromDate,ToDate,Status,TotalOrders,"
                        + "ConfirmedBookings,CancelledBookings,"
                        + "TotalRevenueRM,AverageOccupancyPercent,"
                        + "PeakHour,CancellationRatePercent",
                lines[0]);

        assertEquals(
                "ALL,ALL,OK,3,2,1,64.00,N/A,20:00,33.33",
                lines[1]);
    }

    @Test
    void pdfExportContainsCorrectReportMetrics() {

        String pdf = exportText("PDF");

        assertTrue(pdf.startsWith("%PDF-1.4"));

        assertTrue(pdf.contains(
                "BookMyShow M3 Box-Office Report"));

        assertTrue(pdf.contains("Total Orders: 3"));
        assertTrue(pdf.contains("Confirmed Bookings: 2"));
        assertTrue(pdf.contains("Cancelled Bookings: 1"));
        assertTrue(pdf.contains("Total Revenue: RM 64.00"));
        assertTrue(pdf.contains("Average Occupancy: N/A"));
        assertTrue(pdf.contains("Peak Hour: 20:00"));
        assertTrue(pdf.contains("Cancellation Rate: 33.33%"));

        assertTrue(pdf.stripTrailing().endsWith("%%EOF"));
    }

    @Test
    void pdfStartxrefPointsToActualCrossReferenceTable() {

        String pdf = exportText("PDF");

        int marker = pdf.lastIndexOf("startxref\n");

        assertTrue(marker >= 0);

        String offsetText = pdf.substring(
                marker + "startxref\n".length())
                .split("\\R")[0];

        int offset = Integer.parseInt(offsetText);

        assertTrue(offset >= 0 && offset < pdf.length());

        assertTrue(pdf.substring(offset)
                .startsWith("xref\n"));
    }

    @Test
    void pdfCrossReferenceOffsetsPointToCorrectObjects() {

        String pdf = exportText("PDF");

        int xrefStart = pdf.indexOf("\nxref\n") + 1;

        assertTrue(xrefStart > 0);

        String[] lines = pdf.substring(xrefStart)
                .split("\\R");

        assertEquals("xref", lines[0]);
        assertEquals("0 6", lines[1]);
        assertEquals("0000000000 65535 f", lines[2].trim());

        for (int objectId = 1; objectId <= 5; objectId++) {

            String entry = lines[objectId + 2];

            int offset = Integer.parseInt(
                    entry.substring(0, 10));

            assertTrue(
                    pdf.substring(offset)
                            .startsWith(objectId + " 0 obj"),
                    "Incorrect PDF offset for object "
                            + objectId);
        }
    }

    @Test
    void pdfStreamLengthMatchesActualContent() {

        String pdf = exportText("PDF");

        int lengthStart = pdf.indexOf("/Length ")
                + "/Length ".length();

        int lengthEnd = pdf.indexOf(" >>", lengthStart);

        int declaredLength = Integer.parseInt(
                pdf.substring(lengthStart, lengthEnd));

        int streamStart = pdf.indexOf("\nstream\n")
                + "\nstream\n".length();

        int streamEnd = pdf.indexOf(
                "endstream", streamStart);

        int actualLength = pdf.substring(
                streamStart, streamEnd)
                .getBytes(StandardCharsets.US_ASCII)
                .length;

        assertEquals(declaredLength, actualLength);
    }

    @Test
    void exportFormatIsCaseInsensitiveAndTrimmed() {

        assertTrue(exportText(" PDF ")
                .startsWith("%PDF-1.4"));

        assertTrue(exportText(" csv ")
                .startsWith("FromDate,ToDate"));
    }

    @Test
    void nullFormatDefaultsToCsv() {

        assertTrue(exportText(null)
                .startsWith("FromDate,ToDate"));
    }

    @Test
    void unsupportedFormatIsRejected() {

        var ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.exportBoxOfficeReport(
                        "xlsx", null, null));

        assertTrue(ex.getMessage()
                .contains("UNSUPPORTED_FORMAT"));
    }

    @Test
    void invalidDateRangeIsRejected() {

        var ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.exportBoxOfficeReport(
                        "csv",
                        TEST_DATE.plusDays(1),
                        TEST_DATE));

        assertTrue(ex.getMessage()
                .contains("INVALID_DATE_RANGE"));
    }

    @Test
    void exportAppliesDateFilters() {

        String csv = new String(
                service.exportBoxOfficeReport(
                        "csv",
                        TEST_DATE.plusDays(1),
                        TEST_DATE.plusDays(2)),
                StandardCharsets.UTF_8);

        assertTrue(csv.contains(
                "2027-01-06,2027-01-07,"
                        + "OK,0,0,0,0.00,N/A,N/A,0.0"));
    }

    @Test
    void exportHandlesUnavailableModule4()
            throws Exception {

        FakeModules.inject(
                service, "bookingService", null);

        String csv = exportText("CSV");
        String pdf = exportText("PDF");

        assertTrue(csv.contains(
                "booking data unavailable"));

        assertTrue(pdf.contains(
                "booking data unavailable"));

        assertTrue(pdf.startsWith("%PDF-1.4"));
    }
}
