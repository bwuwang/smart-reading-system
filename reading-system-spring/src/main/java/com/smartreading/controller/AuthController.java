package com.smartreading.controller;

import com.smartreading.dto.LoginRequest;
import com.smartreading.dto.RegisterRequest;
import com.smartreading.entity.UserEntity;
import com.smartreading.repository.UserRepository;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class AuthController {
    private final UserRepository userRepository;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @GetMapping("/csrf/")
    public Map<String, String> csrf(HttpServletResponse response) {
        String token = UUID.randomUUID().toString().replace("-", "");
        Cookie cookie = new Cookie("csrftoken", token);
        cookie.setPath("/");
        response.addCookie(cookie);
        Map<String, String> data = new HashMap<>();
        data.put("csrfToken", token);
        return data;
    }

    @PostMapping("/register/")
    public ApiResponse<Map<String, Object>> register(@RequestBody RegisterRequest req) {
        if (req.getUsername() == null || req.getUsername().isBlank()) {
            return ApiResponse.error(400, "用户名不能为空");
        }
        if (req.getEmail() == null || req.getEmail().isBlank()) {
            return ApiResponse.error(400, "邮箱不能为空");
        }
        if (req.getPassword() == null || req.getPassword().length() < 6) {
            return ApiResponse.error(400, "密码至少6位");
        }
        if (!req.getPassword().equals(req.getPassword2())) {
            return ApiResponse.error(400, "两次密码不一致");
        }
        if (userRepository.existsByUsername(req.getUsername())) {
            return ApiResponse.error(400, "用户名已存在");
        }

        UserEntity user = new UserEntity();
        user.setUsername(req.getUsername());
        user.setEmail(req.getEmail());
        user.setPasswordHash(encoder.encode(req.getPassword()));
        userRepository.save(user);

        Map<String, Object> data = new HashMap<>();
        data.put("username", user.getUsername());
        return ApiResponse.ok("注册成功", data);
    }

    @PostMapping("/login/")
    public ApiResponse<Map<String, Object>> login(@RequestBody LoginRequest req, HttpSession session) {
        if (req.getUsername() == null || req.getPassword() == null) {
            return ApiResponse.error(401, "用户名或密码错误");
        }

        Optional<UserEntity> opt = userRepository.findByUsername(req.getUsername());
        if (opt.isEmpty()) {
            return ApiResponse.error(401, "用户名或密码错误");
        }

        UserEntity user = opt.get();
        if (!encoder.matches(req.getPassword(), user.getPasswordHash())) {
            return ApiResponse.error(401, "用户名或密码错误");
        }

        SessionUtil.setUserId(session, user.getId());

        Map<String, Object> data = new HashMap<>();
        data.put("id", user.getId());
        data.put("username", user.getUsername());
        data.put("email", user.getEmail());
        return ApiResponse.ok("登录成功", data);
    }

    @PostMapping("/logout/")
    public ApiResponse<Map<String, Object>> logout(HttpSession session) {
        SessionUtil.clear(session);
        return ApiResponse.ok("登出成功", null);
    }

    @GetMapping("/user/info/")
    public ApiResponse<Map<String, Object>> userInfo(HttpSession session) {
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        Map<String, Object> data = new HashMap<>();
        data.put("id", user.getId());
        data.put("username", user.getUsername());
        data.put("email", user.getEmail());
        return ApiResponse.ok(data);
    }
}

