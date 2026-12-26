package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourse
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourseCommand
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourseUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.SetCourseActive
import org.rnair.driveplusplus.courseservice.application.usecase.SetCourseActiveUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.UpdateCourse
import org.rnair.driveplusplus.courseservice.application.usecase.UpdateCourseUseCase
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository

@ApplicationScoped
class CreateCourseAdapter(
    repo: CourseRepository,
) : CreateCourse {
    private val delegate = CreateCourseUseCase(repo)

    @Transactional
    override fun execute(cmd: CreateCourseCommand): Course = delegate.execute(cmd)
}

@ApplicationScoped
class UpdateCourseAdapter(
    repo: CourseRepository,
) : UpdateCourse {
    private val delegate = UpdateCourseUseCase(repo)

    @Transactional
    override fun execute(course: Course): Course = delegate.execute(course)
}

@ApplicationScoped
class SetCourseActiveAdapter(
    repo: CourseRepository,
) : SetCourseActive {
    private val delegate = SetCourseActiveUseCase(repo)

    @Transactional
    override fun execute(
        id: CourseId,
        active: Boolean,
    ): Course = delegate.execute(id, active)
}
