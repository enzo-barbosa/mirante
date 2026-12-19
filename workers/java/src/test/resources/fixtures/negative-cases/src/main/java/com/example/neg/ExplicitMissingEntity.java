package com.example.neg;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "missing_table")
public class ExplicitMissingEntity {}
