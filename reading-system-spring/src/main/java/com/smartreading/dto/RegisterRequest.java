package com.smartreading.dto;

public class RegisterRequest {
    private String username;
    private String email;
    private String password;
    private String password2;

    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPassword() { return password; }
    public String getPassword2() { return password2; }

    public void setUsername(String username) { this.username = username; }
    public void setEmail(String email) { this.email = email; }
    public void setPassword(String password) { this.password = password; }
    public void setPassword2(String password2) { this.password2 = password2; }
}
