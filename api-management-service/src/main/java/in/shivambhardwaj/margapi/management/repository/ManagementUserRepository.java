package in.shivambhardwaj.margapi.management.repository;

import in.shivambhardwaj.margapi.management.entity.ManagementUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ManagementUserRepository
        extends JpaRepository<ManagementUser, Long> {

    Optional<ManagementUser> findByUserName(String userName);

    Optional<ManagementUser> findByOrganization_Id(Long organizationId);

    boolean existsByUserName(String userName);
}