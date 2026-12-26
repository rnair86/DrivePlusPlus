package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.courseservice.core.exceptions.CourseNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InvalidCourseException
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class CourseUseCasesTest {
    @Test
    fun createsCourseFromCommand() {
        val command =
            CreateCourseCommand(
                title = "Theory",
                description = "Classroom theory",
                courseType = CourseType.THEORY,
                durationHours = 12,
                price = BigDecimal("150.00"),
            )
        val repo = mockk<CourseRepository>()
        every { repo.save(any()) } answers { firstArg() }

        val saved = CreateCourseUseCase(repo).execute(command)

        assertEquals(command.title, saved.title)
        assertEquals(command.description, saved.description)
        assertEquals(command.courseType, saved.courseType)
        assertEquals(command.durationHours, saved.durationHours)
        assertEquals(command.price, saved.price)
        assertEquals(true, saved.active)
        verify(exactly = 1) { repo.save(any()) }
    }

    @Test
    fun rejectsInvalidValuesOnCreateWithoutSaving() {
        val repo = mockk<CourseRepository>()
        val invalid =
            listOf(
                command().copy(title = " "),
                command().copy(title = "a".repeat(201)),
                command().copy(durationHours = 0),
                command().copy(price = BigDecimal("-0.01")),
                command().copy(price = BigDecimal("100000000.00")),
                command().copy(price = BigDecimal("10.001")),
                command().copy(title = "Theory\u0000"),
                command().copy(description = "Classroom\u0000"),
            )

        invalid.forEach {
            val error = assertThrows<InvalidCourseException>(it.toString()) { CreateCourseUseCase(repo).execute(it) }
            assertEquals("urn:dpp:invalid-course", error.errorType)
        }
        verify(exactly = 0) { repo.save(any()) }
    }

    @Test
    fun acceptsBoundaryValuesOnCreate() {
        val repo = mockk<CourseRepository>()
        every { repo.save(any()) } answers { firstArg() }
        val valid =
            listOf(
                command().copy(description = "", price = BigDecimal.ZERO),
                command().copy(title = "a".repeat(200), durationHours = 1, price = BigDecimal("99999999.99")),
                command().copy(price = BigDecimal("10.500")),
                // 200 characters that take 400 UTF-16 units.
                command().copy(title = "\uD83D\uDE97".repeat(200)),
            )

        valid.forEach { CreateCourseUseCase(repo).execute(it) }

        verify(exactly = valid.size) { repo.save(any()) }
    }

    @Test
    fun rejectsInvalidValuesOnUpdateWithoutSaving() {
        val repo = mockk<CourseRepository>()
        val current = course(CourseId(UUID.randomUUID()))
        val invalid =
            listOf(
                current.copy(title = ""),
                current.copy(durationHours = 0),
                current.copy(price = BigDecimal("-1")),
            )

        invalid.forEach {
            assertThrows<InvalidCourseException>(it.toString()) { UpdateCourseUseCase(repo).execute(it) }
        }
        verify(exactly = 0) { repo.save(any()) }
    }

    @Test
    fun savesThePriceWithTwoDecimals() {
        val repo = mockk<CourseRepository>()
        every { repo.save(any()) } answers { firstArg() }

        // PostgreSQL rejects a zero sent with a huge exponent.
        val saved = CreateCourseUseCase(repo).execute(command().copy(price = BigDecimal("0e-200000")))

        assertEquals(BigDecimal("0.00"), saved.price)

        every { repo.findByCourseIdForUpdate(saved.id) } returns saved
        val updated = UpdateCourseUseCase(repo).execute(saved.copy(price = BigDecimal("200")))

        assertEquals(BigDecimal("200.00"), updated.price)
    }

    @Test
    fun returnsCourseWhenItExists() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002001"))
        val course = course(id)
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseId(id) } returns course

        assertEquals(course, GetCourseUseCase(repo).execute(id))
        verify(exactly = 1) { repo.findByCourseId(id) }
    }

    @Test
    fun throwsWhenCourseDoesNotExist() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002002"))
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseId(id) } returns null

        assertThrows<CourseNotFoundException> { GetCourseUseCase(repo).execute(id) }
    }

    @Test
    fun listsCoursesWithTheProvidedFilters() {
        val page = PageRequest(page = 1, size = 5)
        val expected = PageResult(items = listOf(course(CourseId(UUID.randomUUID()))), page = 1, size = 5, totalElements = 1)
        val repo = mockk<CourseRepository>()
        every { repo.list(true, CourseType.PRACTICAL, page) } returns expected

        val result = ListCoursesUseCase(repo).execute(true, CourseType.PRACTICAL, page)

        assertEquals(expected, result)
        verify(exactly = 1) { repo.list(true, CourseType.PRACTICAL, page) }
    }

    @Test
    fun updatesCourse() {
        val course = course(CourseId(UUID.randomUUID())).copy(title = "Updated")
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseIdForUpdate(course.id) } returns course
        every { repo.save(course) } returns course

        assertEquals(course, UpdateCourseUseCase(repo).execute(course))
        verify(exactly = 1) { repo.save(course) }
    }

    @Test
    fun updateKeepsADeactivationThatLandedAfterItsRead() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002010"))
        val staleRead = course(id).copy(title = "Updated")
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseIdForUpdate(id) } returns course(id).copy(active = false)
        every { repo.save(any()) } answers { firstArg() }

        val updated = UpdateCourseUseCase(repo).execute(staleRead)

        assertEquals("Updated", updated.title)
        assertEquals(false, updated.active)
        verifyOrder {
            repo.findByCourseIdForUpdate(id)
            repo.save(updated)
        }
    }

    @Test
    fun setsActiveOnTheLockedCourse() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002011"))
        val repo = mockk<CourseRepository>()
        every { repo.save(any()) } answers { firstArg() }

        listOf(true, false).forEach { current ->
            every { repo.findByCourseIdForUpdate(id) } returns course(id).copy(active = current)

            assertEquals(course(id).copy(active = false), SetCourseActiveUseCase(repo).execute(id, false))
            assertEquals(course(id), SetCourseActiveUseCase(repo).execute(id, true))
        }
    }

    @Test
    fun refusesToSetActiveOnAMissingCourse() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002012"))
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseIdForUpdate(id) } returns null

        assertThrows<CourseNotFoundException> { SetCourseActiveUseCase(repo).execute(id, false) }
        verify(exactly = 0) { repo.save(any()) }
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        assertNoFrameworkAnnotations(
            CreateCourseUseCase::class.java,
            GetCourseUseCase::class.java,
            ListCoursesUseCase::class.java,
            UpdateCourseUseCase::class.java,
            SetCourseActiveUseCase::class.java,
        )
    }

    @Test
    fun coreAndApplicationSourcesReferenceNoFrameworkPackages() {
        val forbidden = Regex("""\b(jakarta|io\.quarkus|org\.eclipse\.microprofile|io\.smallrye)\.""")
        val offending =
            listOf("core", "application").flatMap { layer ->
                val files =
                    Files.walk(Path.of("src/main/kotlin/org/rnair/driveplusplus/courseservice", layer)).use { paths ->
                        paths.filter { it.toString().endsWith(".kt") }.toList()
                    }
                assertTrue(files.isNotEmpty(), "no Kotlin sources found in $layer")
                files.flatMap { file ->
                    Files.readAllLines(file).filter(forbidden::containsMatchIn).map { "$file: $it" }
                }
            }
        assertTrue(offending.isEmpty(), "framework references found: $offending")
    }

    private fun command() = CreateCourseCommand("Theory", "Classroom theory", CourseType.THEORY, 12, BigDecimal("150.00"))

    private fun course(id: CourseId) =
        Course(
            id = id,
            title = "Theory",
            description = "Classroom theory",
            courseType = CourseType.THEORY,
            durationHours = 12,
            price = BigDecimal("150.00"),
        )
}
