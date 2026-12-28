package com.flowforge.user;

import static com.flowforge.common.Data.*;

import jakarta.persistence.*;
import java.util.*;

@Entity
@Table(name = "users")
public class Account {

  @Id
  public UUID id;

  public String email;

  @com.fasterxml.jackson.annotation.JsonIgnore
  public String password;
}
