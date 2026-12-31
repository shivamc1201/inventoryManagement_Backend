package com.nector.userservice.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChatAdminAccessRepository extends JpaRepository<ChatAdminAccess, Long> {

    List<ChatAdminAccess> findTop200ByOrderByIdDesc();
}
