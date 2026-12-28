package com.flowforge.user;

import static com.flowforge.common.Data.*;

import java.util.*;

public interface Accounts
  extends org.springframework.data.jpa.repository.JpaRepository<Account, UUID>
{
  Optional<Account> findByEmail(String email);
}
