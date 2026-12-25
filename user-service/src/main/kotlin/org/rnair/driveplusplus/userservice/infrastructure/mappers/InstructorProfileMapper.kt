package org.rnair.driveplusplus.userservice.infrastructure.mappers

import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.infrastructure.entities.InstructorProfileJpaEntity

object InstructorProfileMapper {
    fun toDomain(e: InstructorProfileJpaEntity) =
        InstructorProfile(
            UserId(e.userId),
            e.firstName,
            e.lastName,
            e.phone,
            e.licenseCertNumber,
            e.yearsExperience,
            e.specialties.toList(),
            e.vehicleAssigned,
        )

    fun copyTo(
        p: InstructorProfile,
        e: InstructorProfileJpaEntity,
    ) {
        e.firstName = p.firstName
        e.lastName = p.lastName
        e.phone = p.phone
        e.licenseCertNumber = p.licenseCertNumber
        e.yearsExperience = p.yearsExperience
        // Touching an unchanged collection would rewrite its rows.
        if (e.specialties.toList() != p.specialties) {
            e.specialties.clear()
            e.specialties.addAll(p.specialties)
        }
        e.vehicleAssigned = p.vehicleAssigned
    }
}
