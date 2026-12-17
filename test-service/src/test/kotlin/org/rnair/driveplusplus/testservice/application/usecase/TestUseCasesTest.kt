package org.rnair.driveplusplus.testservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCancelledException
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCompletedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestInstructorNotAssignedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestPendingResultException
import org.rnair.driveplusplus.testservice.core.exceptions.TestScheduleNotFoundException
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository
import java.time.Instant
import java.util.UUID

class TestUseCasesTest {
    @Test
    fun schedulesTestAndPublishesScheduledEvent() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000a001")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a002")
        val scheduledAt = Instant.parse("2026-11-20T15:00:00Z")
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val saved =
            ScheduleTestUseCase(repo, publisher).execute(
                studentId,
                TestType.MOCK_THEORY,
                scheduledAt,
                "Room 2",
                examinerId,
            )

        assertEquals(studentId, saved.studentId)
        assertEquals(TestType.MOCK_THEORY, saved.testType)
        assertEquals(scheduledAt, saved.scheduledAt)
        assertEquals("Room 2", saved.location)
        assertEquals(examinerId, saved.examinerOrInstructorId)
        assertEquals(TestScheduleStatus.SCHEDULED, saved.status)
        assertEquals("test.scheduled", envelope.captured.eventType)
        val payload = envelope.captured.payload as TestScheduledPayload
        assertEquals(saved.id.value, payload.testId)
        assertEquals(studentId, payload.studentId)
        assertEquals("MOCK_THEORY", payload.testType)
        assertEquals(scheduledAt, payload.scheduledAt)
    }

    @Test
    fun reschedulesTestAndPublishesEvent() {
        val existing = schedule()
        val newTime = Instant.parse("2026-11-21T15:00:00Z")
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated = RescheduleTestUseCase(repo, publisher).execute(existing.id, newTime)

        assertEquals(newTime, updated.scheduledAt)
        assertEquals(TestScheduleStatus.RESCHEDULED, updated.status)
        assertEquals("test.rescheduled", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any?>
        assertEquals(existing.id.value, payload["testId"])
        assertEquals(existing.scheduledAt, payload["oldTime"])
        assertEquals(newTime, payload["newTime"])
        assertEquals(true, payload.containsKey("supersededReminderEventId"))
        assertEquals(null, payload["supersededReminderEventId"])
    }

    @Test
    fun reschedulesACancelledTest() {
        val existing = schedule(status = TestScheduleStatus.CANCELLED)
        val newTime = Instant.parse("2026-11-22T15:00:00Z")
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs

        val updated = RescheduleTestUseCase(repo, publisher).execute(existing.id, newTime)

        assertEquals(TestScheduleStatus.RESCHEDULED, updated.status)
        assertEquals(newTime, updated.scheduledAt)
    }

    @Test
    fun reschedulingToANewStartMakesTheNewStartEligibleForAReminder() {
        val reminderEventId = UUID.randomUUID()
        val existing = schedule().copy(reminderSentAt = Instant.parse("2026-11-19T16:00:00Z"), reminderEventId = reminderEventId)
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated = RescheduleTestUseCase(repo, publisher).execute(existing.id, Instant.parse("2026-11-21T15:00:00Z"))

        assertEquals(null, updated.reminderSentAt)
        assertEquals(null, updated.reminderEventId)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any?>
        assertEquals(reminderEventId, payload["supersededReminderEventId"])
    }

    @Test
    fun reschedulingToTheSameStartKeepsTheQueuedReminder() {
        val existing = schedule().copy(reminderSentAt = Instant.parse("2026-11-19T16:00:00Z"), reminderEventId = UUID.randomUUID())
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated = RescheduleTestUseCase(repo, publisher).execute(existing.id, existing.scheduledAt)

        assertEquals(existing.reminderSentAt, updated.reminderSentAt)
        assertEquals(existing.reminderEventId, updated.reminderEventId)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any?>
        assertEquals(null, payload["supersededReminderEventId"])
    }

    @Test
    fun reopeningACancelledTestAtTheSameStartMakesItEligibleForAFreshReminder() {
        val reminderEventId = UUID.randomUUID()
        val existing =
            schedule(status = TestScheduleStatus.CANCELLED)
                .copy(reminderSentAt = Instant.parse("2026-11-19T16:00:00Z"), reminderEventId = reminderEventId)
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated = RescheduleTestUseCase(repo, publisher).execute(existing.id, existing.scheduledAt)

        assertEquals(null, updated.reminderSentAt)
        assertEquals(null, updated.reminderEventId)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any?>
        assertEquals(reminderEventId, payload["supersededReminderEventId"])
    }

    @Test
    fun startsAreKeptToTheMicrosecondTheDatabaseStores() {
        val existing = schedule().copy(reminderSentAt = Instant.parse("2026-11-19T16:00:00Z"), reminderEventId = UUID.randomUUID())
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val sameStart = RescheduleTestUseCase(repo, publisher).execute(existing.id, existing.scheduledAt.plusNanos(100))
        val scheduled =
            ScheduleTestUseCase(repo, publisher).execute(
                existing.studentId,
                TestType.MOCK_THEORY,
                Instant.parse("2026-11-20T15:00:00.123456789Z"),
                null,
                null,
            )

        assertEquals(existing.scheduledAt, sameStart.scheduledAt)
        assertEquals(existing.reminderEventId, sameStart.reminderEventId)
        assertEquals(Instant.parse("2026-11-20T15:00:00.123456Z"), scheduled.scheduledAt)
        assertEquals(scheduled.scheduledAt, (envelope.captured.payload as TestScheduledPayload).scheduledAt)
    }

    @Test
    fun throwsWhenReschedulingACompletedTestAndPublishesNothing() {
        val existing = schedule(status = TestScheduleStatus.COMPLETED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestAlreadyCompletedException> {
            RescheduleTestUseCase(repo, publisher).execute(existing.id, Instant.parse("2026-11-21T15:00:00Z"))
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenReschedulingAMissingTest() {
        val id = TestScheduleId(UUID.randomUUID())
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(id) } returns null

        assertThrows<TestScheduleNotFoundException> {
            RescheduleTestUseCase(repo, publisher).execute(id, Instant.parse("2026-11-21T15:00:00Z"))
        }
    }

    @Test
    fun cancelsTestAndPublishesEvent() {
        val existing = schedule()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.updateStatus(existing.id, TestScheduleStatus.CANCELLED) } just runs
        every { publisher.publish(capture(envelope)) } just runs

        CancelTestUseCase(repo, publisher).execute(existing.id)

        assertEquals("test.cancelled", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, UUID>
        assertEquals(existing.id.value, payload["testId"])
        assertEquals(existing.studentId, payload["studentId"])
    }

    @Test
    fun throwsWhenCancellingACompletedTest() {
        val existing = schedule(status = TestScheduleStatus.COMPLETED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestAlreadyCompletedException> { CancelTestUseCase(repo, publisher).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenCancellingAnAlreadyCancelledTest() {
        val existing = schedule(status = TestScheduleStatus.CANCELLED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestAlreadyCancelledException> { CancelTestUseCase(repo, publisher).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun recordsResultAndPublishesEvent() {
        val existing = schedule(status = TestScheduleStatus.RESCHEDULED)
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.recordResult(existing.id, TestResult.PASS, "Clean run") } just runs
        every { publisher.publish(capture(envelope)) } just runs

        RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PASS, "Clean run", null)

        assertEquals("test.result.published", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any>
        assertEquals(existing.id.value, payload["testId"])
        assertEquals(existing.studentId, payload["studentId"])
        assertEquals("PASS", payload["result"])
    }

    @Test
    fun throwsWhenRecordingAPendingResultWithoutLockingOrPublishing() {
        val existing = schedule()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()

        assertThrows<TestPendingResultException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PENDING, null, null)
        }
        verify(exactly = 0) { repo.lockByTestScheduleId(any()) }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun recordsAFailingResultAndPublishesEvent() {
        val existing = schedule()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.recordResult(existing.id, TestResult.FAIL, null) } just runs
        every { publisher.publish(capture(envelope)) } just runs

        RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.FAIL, null, null)

        assertEquals("test.result.published", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any>
        assertEquals("FAIL", payload["result"])
    }

    @Test
    fun throwsWhenRecordingAResultForACompletedTest() {
        val existing = schedule(status = TestScheduleStatus.COMPLETED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestAlreadyCompletedException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.FAIL, null, null)
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenRecordingAResultForACancelledTest() {
        val existing = schedule(status = TestScheduleStatus.CANCELLED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestAlreadyCancelledException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PASS, null, null)
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun recordsAResultForTheAssignedInstructor() {
        val existing = schedule()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing
        every { repo.recordResult(existing.id, TestResult.PASS, null) } just runs
        every { publisher.publish(any()) } just runs

        RecordTestResultUseCase(
            repo,
            publisher,
        ).execute(existing.id, TestResult.PASS, null, existing.examinerOrInstructorId)

        verify(exactly = 1) { repo.recordResult(existing.id, TestResult.PASS, null) }
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenRecordingAResultAsAnInstructorWhoIsNotTheAssignedExaminer() {
        val existing = schedule()
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestInstructorNotAssignedException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PASS, null, UUID.randomUUID())
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenRecordingAResultAsAnInstructorForATestWithNoAssignedExaminer() {
        val assigned = schedule().examinerOrInstructorId
        val existing = schedule().copy(examinerOrInstructorId = null)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestInstructorNotAssignedException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PASS, null, assigned)
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsNotAssignedBeforeTheClosedStateCheckForAWrongInstructor() {
        val existing = schedule(status = TestScheduleStatus.COMPLETED)
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(existing.id) } returns existing

        assertThrows<TestInstructorNotAssignedException> {
            RecordTestResultUseCase(repo, publisher).execute(existing.id, TestResult.PASS, null, UUID.randomUUID())
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenRecordingAResultForAMissingTest() {
        val id = TestScheduleId(UUID.randomUUID())
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(id) } returns null

        assertThrows<TestScheduleNotFoundException> {
            RecordTestResultUseCase(repo, publisher).execute(id, TestResult.PASS, null, null)
        }
        verify(exactly = 0) { repo.recordResult(any(), any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenCancellingAMissingTest() {
        val id = TestScheduleId(UUID.randomUUID())
        val repo = mockk<TestScheduleRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.lockByTestScheduleId(id) } returns null

        assertThrows<TestScheduleNotFoundException> { CancelTestUseCase(repo, publisher).execute(id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun listsTestsForStudent() {
        val studentId = UUID.randomUUID()
        val expected = listOf(schedule(studentId = studentId))
        val repo = mockk<TestScheduleRepository>()
        every { repo.listByStudent(studentId) } returns expected

        assertEquals(expected, ListTestsForStudentUseCase(repo).execute(studentId))
    }

    @Test
    fun getReturnsTheStoredScheduleAndRejectsAMissingOne() {
        val existing = schedule()
        val repo = mockk<TestScheduleRepository>()
        every { repo.findByTestScheduleId(existing.id) } returns existing andThen null

        assertEquals(existing, GetTestScheduleUseCase(repo).execute(existing.id))
        assertThrows<TestScheduleNotFoundException> { GetTestScheduleUseCase(repo).execute(existing.id) }
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        assertNoFrameworkAnnotations(
            ScheduleTestUseCase::class.java,
            RescheduleTestUseCase::class.java,
            CancelTestUseCase::class.java,
            RecordTestResultUseCase::class.java,
            GetTestScheduleUseCase::class.java,
            ListTestsForStudentUseCase::class.java,
        )
    }

    @Test
    fun coreAndApplicationSourcesReferenceNoFrameworkPackages() {
        assertCoreAndApplicationSourcesHaveNoFrameworkImports()
    }

    @Test
    fun rejectsAHibernateImportAndIgnoresCommentsAndLiterals() {
        val source =
            """
            import org.hibernate.Session
            // jakarta.transaction.Transactional
            val note = "io.quarkus.runtime.Startup"
            val session: org.hibernate.Session? = null
            """.trimIndent()

        assertEquals(
            listOf("import org.hibernate.Session", "val session: org.hibernate.Session? = null"),
            frameworkReferenceLines(source),
        )
    }

    @Test
    fun reportsCodeHiddenByACharacterLiteralOrAStringTemplate() {
        val afterChar = "val quote = '\"'\nval entity: jakarta.persistence.Entity? = null"
        val ordinary = "val name = \"\${jakarta.persistence.Entity::class.simpleName}\""
        val triple = "val name = \"\"\"\${jakarta.persistence.Entity::class.simpleName}\"\"\""
        val nested = "/* outer /* inner */ jakarta.persistence.Entity */"

        assertEquals(listOf("val entity: jakarta.persistence.Entity? = null"), frameworkReferenceLines(afterChar))
        assertTrue(frameworkReferenceLines(ordinary).single().contains("jakarta.persistence.Entity"))
        assertTrue(frameworkReferenceLines(triple).single().contains("jakarta.persistence.Entity"))
        assertEquals(emptyList<String>(), frameworkReferenceLines(nested))
    }

    @Test
    fun literalDollarPrefixesDoNotHideTheNextLine() {
        val literal =
            "val marker = \$\$\"\"\"\${\"\"\"\nval entity: jakarta.persistence.Entity? = null"
        val active = "val marker = \$\$\"\"\"\$\${jakarta.persistence.Entity::class.simpleName}\"\"\""
        val closingQuotes =
            "val message = \"\"\"say \"hello\"\"\"\"\nval entity: jakarta.persistence.Entity? = null"

        assertEquals(listOf("val entity: jakarta.persistence.Entity? = null"), frameworkReferenceLines(literal))
        assertTrue(frameworkReferenceLines(active).single().contains("jakarta.persistence.Entity"))
        assertEquals(listOf("val entity: jakarta.persistence.Entity? = null"), frameworkReferenceLines(closingQuotes))
    }

    @Test
    fun rejectsAFrameworkImportWithSpaceOrACommentBeforeTheDot() {
        val spaced = "import jakarta . persistence.Entity"
        val commented = "import jakarta /* note */ . persistence.Entity"

        assertEquals(listOf(spaced), frameworkReferenceLines(spaced))
        assertTrue(frameworkReferenceLines(commented).single().contains("jakarta"))
        assertTrue(frameworkReferenceLines(commented).single().contains("persistence.Entity"))
    }

    @Test
    fun rejectsAFrameworkImportSplitByAMultilineComment() {
        val source = "import jakarta /* note\ncontinued */ . persistence.Entity"

        assertEquals(listOf("import jakarta /* note"), frameworkReferenceLines(source))
    }

    @Test
    fun reportsTheLineAfterACarriageReturnAndABacktickPackageName() {
        val afterCarriageReturn = "val ok = 1\rimport jakarta.persistence.Entity"
        val escaped = "import `jakarta`.persistence.Entity"

        assertEquals(listOf("import jakarta.persistence.Entity"), frameworkReferenceLines(afterCarriageReturn))
        assertEquals(listOf(escaped), frameworkReferenceLines(escaped))
    }

    @Test
    fun aBacktickPhraseIsNotAPackageAndACommentEndsAtACarriageReturn() {
        val phrase = "val label = `read jakarta`.length"
        val lineComment = "// hidden\rimport jakarta.persistence.Entity"
        val blockComment = "/* note\r */\rimport jakarta.persistence.Entity"

        assertEquals(emptyList<String>(), frameworkReferenceLines(phrase))
        assertEquals(listOf("import jakarta.persistence.Entity"), frameworkReferenceLines(lineComment))
        assertEquals(listOf("import jakarta.persistence.Entity"), frameworkReferenceLines(blockComment))
    }

    @Test
    fun aQuoteInsideABacktickNameDoesNotHideTheNextReference() {
        val source = "val `inch \" mark` = 0\nval entity: jakarta.persistence.Entity? = null"

        assertEquals(listOf("val entity: jakarta.persistence.Entity? = null"), frameworkReferenceLines(source))
    }

    private fun schedule(
        status: TestScheduleStatus = TestScheduleStatus.SCHEDULED,
        studentId: UUID = UUID.fromString("00000000-0000-0000-0000-00000000a001"),
    ) = TestSchedule(
        id = TestScheduleId(UUID.fromString("00000000-0000-0000-0000-00000000a010")),
        studentId = studentId,
        testType = TestType.OFFICIAL_ROAD,
        scheduledAt = Instant.parse("2026-11-20T15:00:00Z"),
        location = "Test centre",
        examinerOrInstructorId = UUID.fromString("00000000-0000-0000-0000-00000000a002"),
        status = status,
    )
}
