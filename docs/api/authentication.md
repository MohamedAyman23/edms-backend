# Authentication API

All endpoints are public (no authentication required).

## Endpoints

### 1. Register (First Admin)

**POST** `/api/v1/auth/register`

**Description:** Creates the first administrator account. Works only once.

**Request Body:**

{
  "username": "admin",
  "email": "admin@almanara.com",
  "password": "Admin@123",
  "fullName": "System Administrator"
}


**Response (201 Created):**

{
  "id": "uuid",
  "username": "admin",
  "email": "admin@almanara.com",
  "fullName": "System Administrator",
  "roles": ["ADMINISTRATOR"],
  "permissions": [],
  "accessToken": "jwt-token",
  "refreshToken": "jwt-refresh-token",
  "tokenType": "Bearer"
}

### 2. Login

**POST** `/api/v1/auth/login`

**Request Body:**

{
  "username": "admin",
  "password": "Admin@123"
}


**Response (200 OK):**

{
  "id": "uuid",
  "username": "admin",
  "email": "admin@almanara.com",
  "fullName": "System Administrator",
  "roles": ["ADMINISTRATOR"],
  "permissions": ["USER_READ", "USER_CREATE"],
  "accessToken": "jwt-token",
  "refreshToken": "jwt-refresh-token",
  "tokenType": "Bearer"
}


### 3. Forgot Password

**POST** `/api/v1/auth/forgot-password`

**Request Body:**
```json
{
  "email": "admin@almanara.com"
}
```

**Response (200 OK):** No body.

### 4. Reset Password

**POST** `/api/v1/auth/reset-password`

**Request Body:**
```json
{
  "token": "reset-token-from-email",
  "newPassword": "NewPassword@123"
}
```

**Response (200 OK):** No body.

**Response (400 Bad Request)** `"Invalid or expired token"`: the token is unknown, already used, expired, or belongs to a
disabled account. All four cases give the same answer, so the response reveals nothing about the account.

## Error Responses

| Status | Meaning |
|--------|---------|
| 403 Forbidden | Registration disabled (users already exist) |
| 409 Conflict | Username or email already exists |
| 401 Unauthorized | Invalid credentials |
| 400 Bad Request | Validation fails, or an invalid or expired reset token |

---

[Back to API README](./README.md)
