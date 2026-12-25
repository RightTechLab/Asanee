package com.asanee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity

@Composable
fun ServerScreen(app: AppState, screen: Screen.Server) {
    Page(t("เซิร์ฟเวอร์ LNbits", "LNbits server"), app::back, 16, footer = {
        AppButton(t("ต่อไป", "Next"), enabled = screen.address.isNotBlank(), onClick = app::checkServer)
    }) {
        Labelled(t("ที่อยู่เซิร์ฟเวอร์", "Server address"), { FieldError(screen.problem) }) {
            Field(
                t("ที่อยู่เซิร์ฟเวอร์", "Server address"), screen.address, { typed -> app.edit<Screen.Server> { it.copy(address = typed, problem = null) } },
                placeholder = "lnbits.example.com", edge = edge(screen.problem != null), keyboard = plainKeyboard(KeyboardType.Uri),
            )
        }
        Note(Glyph.Info, t("ใช้ที่อยู่เดียวกับที่คุณเปิด LNbits ในเบราว์เซอร์", "The same address you use to open LNbits in a browser"))
    }
}

private fun edge(bad: Boolean) = if (bad) Palette.Bad else Palette.Edge

@Composable
private fun ServerLine(server: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.Server, 20, Palette.Dim, 2f)
        Text(bareHost(server), color = Palette.Dim)
    }
}

@Composable
fun LoginScreen(app: AppState, screen: Screen.Login) {
    var shown by remember { mutableStateOf(false) }
    val bad = screen.problem == LoginProblem.WrongPassword
    Page(t("เข้าสู่ระบบ LNbits", "Log in to LNbits"), app::back, 16, footer = {
        AppButton(t("เข้าสู่ระบบ", "Log in"), enabled = screen.username.isNotBlank() && screen.password.isNotEmpty(), onClick = app::login)
    }) {
        if (screen.problem == LoginProblem.CodeExpired)
            Banner(Glyph.Clock, t("รหัสหมดเวลาแล้ว ใส่รหัสผ่านอีกครั้ง แล้วใส่รหัสใหม่ที่แอปแสดงตอนนั้น", "The code expired. Enter your password again, then the new code your app shows."), Palette.Warn, urgent = true)
        else if (screen.renews != null)
            Banner(Glyph.Clock, t("การเชื่อมต่อหมดอายุ เข้าสู่ระบบอีกครั้งเพื่อใช้งานต่อ", "Your connection expired. Log in again to continue."), Palette.Warn)
        ServerLine(screen.server)
        Labelled(t("ชื่อผู้ใช้", "Username")) {
            Field(
                t("ชื่อผู้ใช้", "Username"), screen.username, { typed -> app.edit<Screen.Login> { it.copy(username = typed, problem = null) } },
                Modifier.semantics { contentType = ContentType.Username }, edge = edge(bad),
            )
        }
        Labelled(t("รหัสผ่าน", "Password"), { FieldError(t("ชื่อผู้ใช้หรือรหัสผ่านไม่ถูก ลองใส่ใหม่อีกครั้ง", "Wrong username or password. Try again.").takeIf { bad }) }) {
            Field(
                t("รหัสผ่าน", "Password"), screen.password, { typed -> app.edit<Screen.Login> { it.copy(password = typed, problem = null) } },
                Modifier.semantics { contentType = ContentType.Password }, edge = edge(bad),
                keyboard = plainKeyboard(KeyboardType.Password),
                transform = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
            ) {
                IconButton(if (shown) Glyph.Eyeoff else Glyph.Eye, if (shown) t("ซ่อนรหัสผ่าน", "Hide password") else t("ดูรหัสผ่าน", "Show password")) { shown = !shown }
            }
        }
        AppButton(t("ใช้ access token แทน", "Use an access token instead"), kind = ButtonKind.Outline, glyph = Glyph.Key) { app.push(Screen.Token(screen.server, screen.renews)) }
    }
}

@Composable
fun CodeScreen(app: AppState, screen: Screen.Code) {
    Page(t("ยืนยันตัวตน", "Verify it's you"), app::back, 18, footer = {
        AppButton(t("ยืนยัน", "Confirm"), enabled = screen.code.length == 6, onClick = app::submitCode)
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("ใส่รหัส 6 หลัก", "Enter the 6-digit code"), style = type(22, Bold, 1.4f))
            Text(t("เปิดแอปยืนยันตัวตนที่ใช้กับ LNbits แล้วใส่รหัสที่เห็น", "Open the authenticator app you use with LNbits and enter the code it shows"), color = Palette.Dim)
            Field(
                t("ใส่รหัส 6 หลัก", "Enter the 6-digit code"), screen.code,
                { typed -> app.edit<Screen.Code> { it.copy(code = typed.filter { c -> c in '0'..'9' }.take(6), wrong = false) } },
                Modifier.semantics { contentType = ContentType.SmsOtpCode }, placeholder = "••••••", edge = edge(screen.wrong),
                keyboard = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), height = 76,
                // Six digits already fill the field, so these do not grow with the system font.
                style = with(LocalDensity.current) { type(34, Bold).copy(fontSize = 34.dp.toSp(), letterSpacing = 14.dp.toSp(), textAlign = TextAlign.Center) },
            )
            FieldError(t("รหัสไม่ถูก ลองดูในแอปอีกครั้ง", "Wrong code. Look in your authenticator app again.").takeIf { screen.wrong })
        }
        Note(Glyph.Clock, t("รหัสเปลี่ยนทุก 30 วินาที ถ้าใกล้หมดเวลา รอรหัสถัดไปได้", "The code changes every 30 seconds. If it's about to run out, wait for the next one."))
    }
}

@Composable
fun TokenScreen(app: AppState, screen: Screen.Token) {
    Page(t("ใช้ access token", "Use an access token"), app::back, 16, footer = {
        AppButton(t("เชื่อมต่อ", "Connect"), enabled = screen.token.isNotBlank(), onClick = app::useToken)
    }) {
        ServerLine(screen.server)
        Labelled("Access token", { FieldError(t("token นี้ใช้ไม่ได้หรือหมดอายุแล้ว", "This token doesn't work or has expired").takeIf { screen.refused }) }) {
            Field(
                "Access token", screen.token, { typed -> app.edit<Screen.Token> { it.copy(token = typed, refused = false) } },
                placeholder = t("วาง token ที่คัดลอกจาก LNbits", "Paste the token you copied from LNbits"), edge = edge(screen.refused), lines = 4, keyboard = plainKeyboard(KeyboardType.Password),
            )
        }
        Note(Glyph.Info, t("สร้าง token ได้ที่หน้าบัญชีของคุณบนเว็บ LNbits", "You can create a token on your account page in LNbits"))
        Note(Glyph.Warn, t("token นี้ใช้จ่ายเงินได้ อย่าส่งให้ใคร", "This token can spend your money. Don't send it to anyone."), Palette.Warn)
    }
}

@Composable
fun TwoFactorMissingScreen(app: AppState, screen: Screen.TwoFactorMissing) {
    Outcome(
        t("ต้องตั้ง 2FA ก่อน", "Set up 2FA first"), t("เซิร์ฟเวอร์นี้ให้ทุกบัญชีใช้รหัส 6 หลัก แต่บัญชีของคุณยังไม่ได้ตั้ง", "This server needs a 6-digit code for every account, and yours isn't set up yet"),
        { Mark(Glyph.Shield, Palette.Warn) },
        urgent = true,
        footer = {
            AppButton(t("เปิดหน้าเว็บ LNbits", "Open the LNbits website"), glyph = Glyph.Out) {
                app.platform.openUrl(if ("://" in screen.server) screen.server else "https://${screen.server}")
            }
            AppButton(t("ตั้งเสร็จแล้ว เข้าสู่ระบบ", "I've set it up, log in"), kind = ButtonKind.Outline, onClick = app::back)
        },
    ) {
        Column(Modifier, Arrangement.spacedBy(8.dp)) {
            Text(t("1.  เปิดหน้าเว็บ LNbits แล้วเข้าสู่ระบบ", "1.  Open the LNbits website and log in"))
            Text(t("2.  ไปที่หน้าบัญชี แล้วตั้ง 2FA", "2.  Go to your account page and set up 2FA"))
            Text(t("3.  กลับมาที่แอปนี้ แล้วเข้าสู่ระบบอีกครั้ง", "3.  Come back to this app and log in again"))
        }
    }
}
