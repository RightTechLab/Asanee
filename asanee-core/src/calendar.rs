//! Months on a Bangkok calendar (UTC+7, no daylight saving) and the timestamps LNbits sends.

const BANGKOK_OFFSET: i64 = 7 * 3600;

/// The Unix seconds `[start, end)` of a Bangkok month. `None` when `month` is not 1 to 12.
pub fn bangkok_month(year: i32, month: u32) -> Option<(i64, i64)> {
    if !(1..=12).contains(&month) {
        return None;
    }
    let (y, m) = (i64::from(year), i64::from(month));
    let start = |y, m| days_from_civil(y, m, 1) * 86_400 - BANGKOK_OFFSET;
    Some((start(y, m), if m == 12 { start(y + 1, 1) } else { start(y, m + 1) }))
}

/// `2026-12-02T17:00:00.123+00:00` as Unix seconds. LNbits means UTC when it gives no offset.
pub fn parse_utc(text: &str) -> Option<i64> {
    let num = |range: std::ops::Range<usize>| text.get(range)?.parse::<i64>().ok();
    let (y, mo, d, h, mi, s) = (num(0..4)?, num(5..7)?, num(8..10)?, num(11..13)?, num(14..16)?, num(17..19)?);
    if !(1..=12).contains(&mo) || !(1..=31).contains(&d) {
        return None;
    }
    let zone = text.get(19..)?.trim_start_matches(|c: char| c == '.' || c.is_ascii_digit());
    let offset = match zone.as_bytes().first() {
        Some(sign @ (b'+' | b'-')) => {
            let digits: String = zone[1..].chars().filter(char::is_ascii_digit).collect();
            let seconds = digits.get(0..2)?.parse::<i64>().ok()? * 3600 + digits.get(2..4)?.parse::<i64>().ok()? * 60;
            if *sign == b'+' { seconds } else { -seconds }
        }
        _ => 0,
    };
    Some(days_from_civil(y, mo, d) * 86_400 + h * 3600 + mi * 60 + s - offset)
}

// Howard Hinnant's civil calendar algorithm (proleptic Gregorian).
fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn months_start_at_17_utc_of_the_day_before() {
        assert_eq!(bangkok_month(2026, 12), Some((parse_utc("2026-11-30T17:00:00").unwrap(), parse_utc("2026-12-31T17:00:00").unwrap())));
        assert_eq!(bangkok_month(2026, 13), None);
    }

    #[test]
    fn reads_the_shapes_lnbits_sends() {
        for same in ["2026-12-02T17:00:00", "2026-12-02 17:00:00.123456", "2026-12-02T17:00:00Z", "2026-12-02T17:00:00.5+00:00", "2026-12-03T00:00:00+07:00"] {
            assert_eq!(parse_utc(same), Some(1_796_230_800), "{same}");
        }
        for bad in ["", "yesterday", "2026-13-02T17:00:00", "ก2026-12-02T17:00:00"] {
            assert_eq!(parse_utc(bad), None, "{bad}");
        }
    }
}
