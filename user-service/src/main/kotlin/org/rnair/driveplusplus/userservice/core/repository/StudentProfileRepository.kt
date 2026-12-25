package org.rnair.driveplusplus.userservice.core.repository

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentView
import org.rnair.driveplusplus.userservice.core.model.UserId

interface StudentProfileRepository {
    fun save(profile: StudentProfile): StudentProfile

    fun findByUserId(id: UserId): StudentProfile?

    fun findViewByUserId(id: UserId): StudentView?

    /** Like [findViewByUserId], and holds the profile row until the transaction ends. */
    fun findViewByUserIdForUpdate(id: UserId): StudentView?

    fun search(
        query: String?,
        page: PageRequest,
    ): PageResult<StudentView>
}
