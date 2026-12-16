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
    fun locksTheCourseBeforeSavingADeactivation() {
        val id = CourseId(UUID.fromString("00000000-0000-0000-0000-000000002010"))
        val deactivated = course(id).copy(active = false)
        val repo = mockk<CourseRepository>()
        every { repo.findByCourseIdForUpdate(id) } returns course(id)
        every { repo.save(deactivated) } returns deactivated

        assertEquals(deactivated, UpdateCourseUseCase(repo).execute(deactivated))
        verifyOrder {
            repo.findByCourseIdForUpdate(id)
            repo.save(deactivated)
        }
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        val useCases =
            listOf(
                CreateCourseUseCase::class.java,
                GetCourseUseCase::class.java,
                ListCoursesUseCase::class.java,
                UpdateCourseUseCase::class.java,
                CreateClassBatchUseCase::class.java,
                ListBatchesUseCase::class.java,
                EnrollStudentUseCase::class.java,
                WithdrawEnrollmentUseCase::class.java,
                GetEnrollmentUseCase::class.java,
                ListEnrollmentsForStudentUseCase::class.java,
                ScheduleSessionUseCase::class.java,
                RescheduleSessionUseCase::class.java,
                CancelSessionUseCase::class.java,
                ListSessionsForBatchUseCase::class.java,
            )
        val annotations =
            useCases.flatMap { useCase ->
                val constructors =
                    useCase.declaredConstructors.flatMap {
                        it.declaredAnnotations.toList() + it.parameterAnnotations.flatten()
                    }
                val methods =
                    useCase.declaredMethods.flatMap {
                        it.declaredAnnotations.toList() + it.parameterAnnotations.flatten()
                    }
                (useCase.declaredAnnotations.toList() + constructors + methods)
                    .map { "${useCase.simpleName} @${it.annotationClass.java.name}" }
            }
        val frameworkAnnotations =
            annotations.filter {
                listOf(" @jakarta.", " @io.quarkus.", " @org.eclipse.microprofile.").any(it::contains)
            }
        assertTrue(frameworkAnnotations.isEmpty(), "framework annotations found: $frameworkAnnotations")
    }

    @Test
    fun coreAndApplicationSourcesImportNoFrameworkPackages() {
        val forbidden = Regex("""^\s*import\s+(jakarta|io\.quarkus|org\.eclipse\.microprofile|io\.smallrye)\.""")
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
        assertTrue(offending.isEmpty(), "framework imports found: $offending")
    }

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
