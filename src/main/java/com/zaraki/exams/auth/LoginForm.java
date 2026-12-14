package com.zaraki.exams.auth;

import com.zaraki.exams.database.DatabaseEngine;
import com.zaraki.exams.repository.IUserRepository;
import com.zaraki.exams.repository.UserRepositoryImpl;
import com.zaraki.exams.util.LoggerUtil;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Modality;

import java.sql.*;

public class LoginForm {

    /** Deliberately identical for unknown user and wrong password (no account enumeration). */
    private static final String INVALID_CREDENTIALS = "Invalid username or password.";
    private static final int MIN_PASSWORD_LENGTH = 8;

    private final DatabaseEngine db;
    private final IUserRepository userRepository = new UserRepositoryImpl();
    private Runnable onLoginSuccess;

    private final TextField usernameField = new TextField();
    private final PasswordField passwordField = new PasswordField();
    private final Label errorLabel = new Label();
    private String loggedInUser = "";
    private String loggedInUsername = "";
    private String loggedInRole = "";
    private long loggedInUserId;

    public LoginForm(DatabaseEngine db, Runnable onLoginSuccess) {
        this.db = db;
        this.onLoginSuccess = onLoginSuccess;
    }

    public void setOnLoginSuccess(Runnable onLoginSuccess) {
        this.onLoginSuccess = onLoginSuccess;
    }

    public VBox getView() {
        VBox root = new VBox();
        root.setAlignment(Pos.CENTER);
        root.setStyle("-fx-background-color: #1a237e;");

        VBox card = new VBox(15);
        card.setAlignment(Pos.CENTER);
        card.setMaxWidth(380);
        card.setPadding(new Insets(40, 35, 40, 35));
        card.setStyle("-fx-background-color: white; -fx-background-radius: 12; "
            + "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.3), 20, 0, 0, 5);");

        HBox titleRow = new HBox(12);
        titleRow.setAlignment(Pos.CENTER);
        ImageView logoView = null;
        try {
            Image logo = new Image(getClass().getResourceAsStream("/images/school_logo.jpeg"));
            logoView = new ImageView(logo);
            logoView.setFitWidth(40);
            logoView.setFitHeight(40);
            logoView.setPreserveRatio(true);
        } catch (Exception ignored) {}

        VBox titleBlock = new VBox(0);
        titleBlock.setAlignment(Pos.CENTER);
        Label title = new Label("THORIUM");
        title.setFont(Font.font("System", FontWeight.BOLD, 26));
        title.setTextFill(Color.web("#1a237e"));

        Label subtitle = new Label("Exam Analysis System");
        subtitle.setFont(Font.font("System", 14));
        subtitle.setTextFill(Color.gray(0.5));
        titleBlock.getChildren().addAll(title, subtitle);
        if (logoView != null) titleRow.getChildren().add(logoView);
        titleRow.getChildren().add(titleBlock);

        Label loginLabel = new Label("Sign In");
        loginLabel.setFont(Font.font("System", FontWeight.BOLD, 16));
        loginLabel.setTextFill(Color.DARKGRAY);

        usernameField.setPromptText("Username");
        usernameField.setPrefHeight(40);
        usernameField.setStyle("-fx-font-size: 14; -fx-background-radius: 6; -fx-border-color: #ddd; -fx-border-radius: 6;");

        passwordField.setPromptText("Password");
        passwordField.setPrefHeight(40);
        passwordField.setStyle("-fx-font-size: 14; -fx-background-radius: 6; -fx-border-color: #ddd; -fx-border-radius: 6;");

        errorLabel.setTextFill(Color.RED);
        errorLabel.setFont(Font.font("System", 12));

        Button loginBtn = new Button("Login");
        loginBtn.setPrefHeight(40);
        loginBtn.setPrefWidth(200);
        loginBtn.setStyle("-fx-background-color: #1a237e; -fx-text-fill: white; -fx-font-size: 14; -fx-font-weight: bold; -fx-background-radius: 6;");
        loginBtn.setOnAction(e -> attemptLogin());

        passwordField.setOnAction(e -> attemptLogin());

        VBox separator = new VBox();
        separator.setPrefHeight(10);

        card.getChildren().addAll(titleRow, separator, loginLabel, usernameField, passwordField, errorLabel, loginBtn);
        root.getChildren().add(card);
        return root;
    }

    private void attemptLogin() {
        String username = usernameField.getText().trim();
        String password = passwordField.getText().trim();
        if (username.isEmpty() || password.isEmpty()) {
            errorLabel.setText("Enter both username and password.");
            return;
        }

        LoggerUtil.info("Login attempt for user: '" + username + "'");
        String sql = "SELECT id, password_hash, salt, full_name, role, must_change_password "
            + "FROM users WHERE username = ?";
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String hash = rs.getString("password_hash");
                String salt = rs.getString("salt");
                int mustChange = rs.getInt("must_change_password");
                if (PasswordUtils.verify(password, salt, hash)) {
                    loggedInUserId = rs.getLong("id");
                    loggedInUser = rs.getString("full_name");
                    loggedInUsername = username;
                    loggedInRole = rs.getString("role");
                    rs.close();
                    LoggerUtil.info("Login SUCCESS for user: '" + username + "' role=" + loggedInRole);
                    if (mustChange != 0 && !promptForNewPassword()) {
                        LoggerUtil.warn("Login cancelled: password change required for user: '" + username + "'");
                        errorLabel.setText("You must set a new password to continue.");
                        return;
                    }
                    if (onLoginSuccess != null) onLoginSuccess.run();
                } else {
                    LoggerUtil.warn("Login FAILED: invalid credentials for user: '" + username + "'");
                    errorLabel.setText(INVALID_CREDENTIALS);
                }
            } else {
                LoggerUtil.warn("Login FAILED: invalid credentials for user: '" + username + "'");
                errorLabel.setText(INVALID_CREDENTIALS);
            }
        } catch (SQLException e) {
            LoggerUtil.severe("Login database error: " + e.getMessage());
            errorLabel.setText("Database error: " + e.getMessage());
        }
    }

    /**
     * Modal "Set a new password" step, shown when the account still carries the
     * default/temporary password. Must complete before {@code onLoginSuccess} runs.
     *
     * @return true when a new password was stored and the flag cleared
     */
    private boolean promptForNewPassword() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.setTitle("Set a new password");
        dialog.setHeaderText("Your account still uses its temporary password.\n"
            + "Choose a new password to continue.");

        ButtonType saveType = new ButtonType("Set password", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveType, ButtonType.CANCEL);

        PasswordField newPassword = new PasswordField();
        newPassword.setPromptText("New password (min " + MIN_PASSWORD_LENGTH + " characters)");
        PasswordField confirmPassword = new PasswordField();
        confirmPassword.setPromptText("Confirm new password");

        Label message = new Label();
        message.setTextFill(Color.RED);
        message.setWrapText(true);

        VBox content = new VBox(10,
            new Label("New password"), newPassword,
            new Label("Confirm password"), confirmPassword,
            message);
        content.setPadding(new Insets(10, 0, 0, 0));
        dialog.getDialogPane().setContent(content);

        Button saveButton = (Button) dialog.getDialogPane().lookupButton(saveType);
        saveButton.addEventFilter(ActionEvent.ACTION, event -> {
            String pw = newPassword.getText();
            if (pw.length() < MIN_PASSWORD_LENGTH) {
                message.setText("Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
                event.consume();
            } else if (!pw.equals(confirmPassword.getText())) {
                message.setText("The two passwords do not match.");
                event.consume();
            }
        });

        Platform.runLater(newPassword::requestFocus);
        var result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != saveType) {
            return false;
        }

        String newPass = newPassword.getText();
        try {
            String salt = PasswordUtils.generateSalt();
            String hash = PasswordUtils.hashPassword(newPass, salt);
            userRepository.changePassword(loggedInUserId, hash, salt);
            userRepository.clearMustChangePassword(loggedInUserId);
            LoggerUtil.info("Password changed at first login for user: '" + loggedInUsername + "'");
            return true;
        } catch (RuntimeException e) {
            LoggerUtil.severe("Failed to store new password: " + e.getMessage());
            Alert alert = new Alert(Alert.AlertType.ERROR,
                "Could not save the new password: " + e.getMessage());
            alert.initModality(Modality.APPLICATION_MODAL);
            alert.showAndWait();
            return false;
        }
    }

    public String getLoggedInUser() { return loggedInUser; }
    public String getLoggedInUsername() { return loggedInUsername; }
    public String getLoggedInRole() { return loggedInRole; }
    public long getLoggedInUserId() { return loggedInUserId; }
}
