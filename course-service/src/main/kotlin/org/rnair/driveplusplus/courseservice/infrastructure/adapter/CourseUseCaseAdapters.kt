package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourse
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourseCommand
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourseUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.UpdateCourse
import org.rnair.driveplusplus.courseservice.application.usecase.UpdateCourseUseCase
import org.rnair.driveplusplus.courseservice.core.models.Course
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
