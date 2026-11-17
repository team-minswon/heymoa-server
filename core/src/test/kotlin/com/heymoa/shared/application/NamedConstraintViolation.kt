package com.heymoa.shared.application

import java.sql.SQLException

class NamedConstraintViolation(message: String, val constraintName: String) : SQLException(message)
