-- ============================================================
-- V15__seed_password_reset_email_template.sql
--
-- Seeds the default "password_reset" email template used by
-- PasswordResetService. Variables: {{fullName}}, {{resetLink}}.
-- ON CONFLICT DO NOTHING: an existing (possibly customised)
-- template with the same name is never overwritten. The
-- template stays editable through /api/v1/email-templates.
-- ============================================================

INSERT INTO email_templates (name, subject, body, description)
VALUES (
    'password_reset',
    'Almanara EDMS - Password Reset',
    '<html><body style="font-family: Arial, sans-serif; color: #222;">'
    || '<p>Hello {{fullName}},</p>'
    || '<p>We received a request to reset your Almanara EDMS password. '
    || 'Use the link below to choose a new password. The link expires in 30 minutes and can be used once.</p>'
    || '<p><a href="{{resetLink}}">Reset your password</a></p>'
    || '<p>If the button does not work, copy this address into your browser:<br>{{resetLink}}</p>'
    || '<p>If you did not request this, you can ignore this email; your password will not change.</p>'
    || '</body></html>',
    'Default password reset email. Variables: fullName, resetLink.'
)
ON CONFLICT (name) DO NOTHING;
