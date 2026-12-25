package org.rnair.driveplusplus.userservice.core.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.InstructorView
import org.rnair.driveplusplus.userservice.core.model.UserId

interface InstructorProfileRepository {
    fun save(profile: InstructorProfile): InstructorProfile

    fun findByUserId(id: UserId): InstructorProfile?

    fun findViewByUserId(id: UserId): InstructorView?

    fun findAll(
        query: String?,
        page: PageRequest,
    ): PageResult<InstructorView>
}
