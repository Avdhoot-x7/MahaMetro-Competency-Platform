package in.mahametro.competency.proctoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.NetworkRanges;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 4: proctoring rules the server enforces on its own. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StrictProctoringTest {

    /** Smallest valid JPEG header, enough for the upload type check. */
    private static final byte[] JPEG = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0, (byte) 0xFF, (byte) 0xD9};

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired AssessmentTestRepository tests;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired DeliveryService deliveryService;
    @Autowired ProctoringService proctoringService;
    @Autowired ProctoringPolicy policy;
    @Autowired AttemptRepository attempts;
    @Autowired AttemptItemRepository attemptItems;

    private Employee candidate() {
        return employees.save(new Employee("PRC-C-" + System.nanoTime(), "Proctored Candidate"));
    }

    private AssessmentTest officialTest(String kind, boolean camera) {
        AssessmentTest t = new AssessmentTest("PRC-" + System.nanoTime(), "Strict test", kind, 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t.setRequireCamera(camera);
        t.setMaxTabSwitches(3);
        t.setItemsPerCompetency(5);
        t.setMaxItems(5);
        t = tests.save(t);
        for (int i = 0; i < 3; i++) {
            Question q = new Question("PRC-Q-" + i + "-" + System.nanoTime(), "C01", "Question " + i, "AUTHOR");
            q.setTopicNo("PRC-" + i + "-" + System.nanoTime());
            q.setStatus(Question.APPROVED);
            q = questions.save(q);
            options.save(new QuestionOption(q.getId(), 0, "Right", true));
            options.save(new QuestionOption(q.getId(), 1, "Wrong", false));
        }
        return t;
    }

    @Test
    void networkListsMatchOnlyTheirOwnAddresses() {
        assertTrue(NetworkRanges.allows("", "8.8.8.8"));
        assertTrue(NetworkRanges.allows("10.20.0.0/16, 192.168.5.7", "10.20.33.4"));
        assertTrue(NetworkRanges.allows("10.20.0.0/16, 192.168.5.7", "192.168.5.7"));
        assertFalse(NetworkRanges.allows("10.20.0.0/16", "10.21.0.1"));
        assertFalse(NetworkRanges.allows("10.20.0.0/16", null));
        assertFalse(NetworkRanges.allows("10.20.0.0/16", "not-an-ip"));
        assertTrue(NetworkRanges.allows("10.20.0.0/16", "::ffff:10.20.1.1"));
        assertNull(NetworkRanges.validate("10.0.0.0/8, fd00::/64"));
        assertNotNull(NetworkRanges.validate("0.0.0.0/0"));
        assertNotNull(NetworkRanges.validate("office.example.org"));
    }

    @Test
    void startPinIsRequiredForANewStart() {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T0, false);
        t.setStartPin("482913");
        tests.save(t);
        Long id = t.getId();

        assertThrows(IllegalStateException.class, () -> deliveryService.startOrResumeAttempt(id, cand, "", "127.0.0.1"));
        assertThrows(IllegalStateException.class, () -> deliveryService.startOrResumeAttempt(id, cand, "111111", "127.0.0.1"));
        Attempt a = deliveryService.startOrResumeAttempt(id, cand, "482913", "127.0.0.1");
        assertTrue(a.isInProgress());
        // Resuming the open attempt does not ask again.
        assertEquals(a.getId(), deliveryService.startOrResumeAttempt(id, cand, "", "127.0.0.1").getId());
    }

    @Test
    void networkLockRefusesOutsideAddresses() {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T0, false);
        t.setAllowedNetworks("10.20.0.0/16");
        tests.save(t);
        Long id = t.getId();

        assertThrows(IllegalStateException.class, () -> deliveryService.startOrResumeAttempt(id, cand, null, "203.0.113.9"));
        assertTrue(deliveryService.startOrResumeAttempt(id, cand, null, "10.20.4.5").isInProgress());
    }

    @Test
    void cameraTestRefusesAnswersUntilThePhotoArrives() throws Exception {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T1, false); // T1: camera is compulsory even with the box unticked
        assertTrue(t.isCameraMandatory());
        Attempt a = deliveryService.startOrResumeAttempt(t.getId(), cand);

        mockMvc.perform(post("/delivery/attempts/" + a.getId() + "/answer").with(user(cand.getEmpId())).with(csrf())
                        .param("position", "1").param("selectedOptions", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false));

        mockMvc.perform(multipart("/delivery/attempts/" + a.getId() + "/snapshot")
                        .file(new MockMultipartFile("file", "s.jpg", "image/jpeg", JPEG))
                        .param("purpose", "start")
                        .with(user(cand.getEmpId())).with(csrf()))
                .andExpect(status().isOk());
        Attempt reloaded = attempts.findById(a.getId()).orElseThrow();
        assertNotNull(reloaded.getStartPhotoMediaId());
        assertNotNull(reloaded.getLastSnapshotAt());

        mockMvc.perform(post("/delivery/attempts/" + a.getId() + "/answer").with(user(cand.getEmpId())).with(csrf())
                        .param("position", "1").param("selectedOptions", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
    }

    @Test
    void snapshotMustBeASmallImage() throws Exception {
        Employee cand = candidate();
        Attempt a = deliveryService.startOrResumeAttempt(officialTest(AssessmentTest.KIND_T1, true).getId(), cand);
        assertThrows(IllegalArgumentException.class, () -> proctoringService.saveSnapshot(a.getId(), cand,
                new MockMultipartFile("file", "x.txt", "text/plain", "hello".getBytes()), "start"));
    }

    @Test
    void alertsGoWarnThenPauseThenSubmit() {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T0, false);
        Attempt a = deliveryService.startOrResumeAttempt(t.getId(), cand);

        assertEquals("WARN", proctoringService.recordEventAndEvaluate(a.getId(), cand, "blur", "").action());
        assertEquals("WARN", proctoringService.recordEventAndEvaluate(a.getId(), cand, "tab_hidden", "").action());
        assertEquals("PAUSE", proctoringService.recordEventAndEvaluate(a.getId(), cand, "fullscreen_exit", "").action());

        Attempt paused = attempts.findById(a.getId()).orElseThrow();
        assertTrue(paused.isPausedAt(LocalDateTime.now()));
        assertThrows(IllegalStateException.class, () -> deliveryService.recordAnswer(a.getId(), cand, 1, "1", "", 5));

        assertEquals("AUTO_SUBMITTED", proctoringService.recordEventAndEvaluate(a.getId(), cand, "blur", "").action());
        assertFalse(attempts.findById(a.getId()).orElseThrow().isInProgress());
    }

    @Test
    void unknownEventNamesAreIgnored() {
        Employee cand = candidate();
        Attempt a = deliveryService.startOrResumeAttempt(officialTest(AssessmentTest.KIND_T0, false).getId(), cand);
        assertEquals("OK", proctoringService.recordEventAndEvaluate(a.getId(), cand, "<script>", "x").action());
        assertTrue(proctoringService.getEventsForAttempt(a.getId()).isEmpty());
    }

    @Test
    void longSilenceFromTheExamPageSendsThePaperToAProctor() {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T0, false);
        Attempt a = deliveryService.startOrResumeAttempt(t.getId(), cand);
        a.setLastHeartbeatAt(LocalDateTime.now().minusMinutes(5));
        attempts.save(a);

        policy.onHeartbeat(a, t, "127.0.0.1", LocalDateTime.now());
        attempts.save(a);
        assertTrue(a.getOfflineSeconds() > ProctoringPolicy.OFFLINE_FLAG_SECONDS);

        Attempt submitted = deliveryService.submitAttempt(a.getId(), cand);
        assertEquals(Attempt.STATUS_FLAGGED, submitted.getStatus());
        assertTrue(submitted.getFlagReason().contains("out of contact"), submitted.getFlagReason());
    }

    @Test
    void cameraTestWithoutAnyPhotoIsFlagged() {
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T2, true);
        Attempt a = deliveryService.startOrResumeAttempt(t.getId(), cand);
        Attempt submitted = deliveryService.submitAttempt(a.getId(), cand);
        assertEquals(Attempt.STATUS_FLAGGED, submitted.getStatus());
        assertTrue(submitted.getFlagReason().contains("No opening camera photo"), submitted.getFlagReason());
    }

    @Test
    void timePerQuestionIsMeasuredByTheServer() {
        Employee cand = candidate();
        Attempt a = deliveryService.startOrResumeAttempt(officialTest(AssessmentTest.KIND_T0, false).getId(), cand);
        deliveryService.trackItemOpened(a, 1);
        a.setCurrentPosEnteredAt(LocalDateTime.now().minusSeconds(40));
        deliveryService.trackItemOpened(a, 2);

        List<AttemptItem> items = attemptItems.findByAttemptIdOrderByPositionAsc(a.getId());
        int first = items.get(0).getServerSeconds();
        assertTrue(first >= 39 && first <= 45, "server time was " + first);
    }

    @Test
    void liveConsoleIsForProctorsOnly() throws Exception {
        Employee proctor = employees.save(new Employee("PRC-P-" + System.nanoTime(), "Proctor"));
        employeeRoles.save(new EmployeeRole(proctor.getId(), "proctor", "ALL", "", "test"));
        Employee cand = candidate();
        AssessmentTest t = officialTest(AssessmentTest.KIND_T0, false);
        t.setStartPin("123456");
        tests.save(t);
        deliveryService.startOrResumeAttempt(t.getId(), cand, "123456", "127.0.0.1");

        mockMvc.perform(get("/proctor/live").with(user(proctor.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/proctor/live").with(user(cand.getEmpId())))
                .andExpect(status().isForbidden());
    }
}
