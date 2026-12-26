package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.paging.PageRequest
import org.rnair.driveplusplus.courseservice.core.exceptions.CourseNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InvalidCourseException
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import java.math.BigDecimal
import java.util.UUID

private const val MAX_TITLE_LENGTH = 200

// The bounds of the NUMERIC(10,2) price column, which would otherwise round extra decimals.
private val MAX_PRICE = BigDecimal("99999999.99")

private fun requireValidCourse(
    title: String,
    description: String,
    durationHours: Int,
    price: BigDecimal,
) {
    if (title.isBlank()) throw InvalidCourseException("title must not be blank")
    // PostgreSQL cannot store NUL, and its VARCHAR limit counts code points.
    if ('\u0000' in title || '\u0000' in description) throw InvalidCourseException("text must not contain NUL characters")
    if (title.codePointCount(0, title.length) >
        MAX_TITLE_LENGTH
    ) {
        throw InvalidCourseException("title must be at most $MAX_TITLE_LENGTH characters")
    }
    if (durationHours < 1) throw InvalidCourseException("durationHours must be at least 1")
    if (price.signum() < 0 || price > MAX_PRICE) throw InvalidCourseException("price must be from 0 to $MAX_PRICE")
    if (price.stripTrailingZeros().scale() > 2) throw InvalidCourseException("price must have at most 2 decimals")
}

data class CreateCourseCommand(
    val title: String,
    val description: String,
    val courseType: CourseType,
    val durationHours: Int,
    val price: BigDecimal,
)

interface CreateCourse {
    fun execute(cmd: CreateCourseCommand): Course
}

class CreateCourseUseCase(
    private val repo: CourseRepository,
) : CreateCourse {
    override fun execute(cmd: CreateCourseCommand): Course {
        requireValidCourse(cmd.title, cmd.description, cmd.durationHours, cmd.price)
        val price = cmd.price.setScale(2)
        return repo.save(Course(CourseId(UUID.randomUUID()), cmd.title, cmd.description, cmd.courseType, cmd.durationHours, price))
    }
}

class GetCourseUseCase(
    private val repo: CourseRepository,
) {
    fun execute(id: CourseId): Course = repo.findByCourseId(id) ?: throw CourseNotFoundException(id)
}

class ListCoursesUseCase(
    private val repo: CourseRepository,
) {
    fun execute(
        activeOnly: Boolean,
        type: CourseType?,
        page: PageRequest,
    ) = repo.list(activeOnly, type, page)
}

interface UpdateCourse {
    fun execute(course: Course): Course
}

class UpdateCourseUseCase(
    private val repo: CourseRepository,
) : UpdateCourse {
    override fun execute(course: Course): Course {
        requireValidCourse(course.title, course.description, course.durationHours, course.price)
        val locked = repo.findByCourseIdForUpdate(course.id) ?: throw CourseNotFoundException(course.id)
        return repo.save(course.copy(price = course.price.setScale(2), active = locked.active))
    }
}

interface SetCourseActive {
    fun execute(
        id: CourseId,
        active: Boolean,
    ): Course
}

class SetCourseActiveUseCase(
    private val repo: CourseRepository,
) : SetCourseActive {
    override fun execute(
        id: CourseId,
        active: Boolean,
    ): Course {
        val locked = repo.findByCourseIdForUpdate(id) ?: throw CourseNotFoundException(id)
        return repo.save(locked.copy(active = active))
    }
}
