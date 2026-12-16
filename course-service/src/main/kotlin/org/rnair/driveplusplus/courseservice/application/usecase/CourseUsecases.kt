package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.paging.PageRequest
import org.rnair.driveplusplus.courseservice.core.exceptions.CourseNotFoundException
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import java.math.BigDecimal
import java.util.UUID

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
    override fun execute(cmd: CreateCourseCommand): Course =
        repo.save(Course(CourseId(UUID.randomUUID()), cmd.title, cmd.description, cmd.courseType, cmd.durationHours, cmd.price))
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
        repo.findByCourseIdForUpdate(course.id)
        return repo.save(course)
    }
}
