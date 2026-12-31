#!/usr/bin/env python3
"""Generates evals/pii/cases.jsonl: synthetic texts with the personal data they contain.

Each case is {"id", "text", "expected": [{"type", "value"}], "kind"}. Cases 501 onwards cover
bank account numbers and postal addresses. Every value is synthetic:
Aadhaar numbers are random digits with a correct Verhoeff check digit, cards are random digits
with a correct Luhn check digit, and so on. Negative cases contain look-alikes that must NOT be
flagged: 12-digit numbers with a wrong Verhoeff digit, cards with a wrong Luhn digit, PANs with
an invalid holder-type letter, order and invoice numbers, timestamps, pin codes and amounts.

Deterministic. Run from the repo root:
    python3 evals/pii/generate.py
"""
import json
import random
import string
from collections import Counter
from pathlib import Path

random.seed(20261210)
OUT = Path(__file__).with_name("cases.jsonl")

# --- Verhoeff (same tables as ai.prahari.pii.Checksums) -----------------------------------
D = [[0, 1, 2, 3, 4, 5, 6, 7, 8, 9], [1, 2, 3, 4, 0, 6, 7, 8, 9, 5], [2, 3, 4, 0, 1, 7, 8, 9, 5, 6],
     [3, 4, 0, 1, 2, 8, 9, 5, 6, 7], [4, 0, 1, 2, 3, 9, 5, 6, 7, 8], [5, 9, 8, 7, 6, 0, 4, 3, 2, 1],
     [6, 5, 9, 8, 7, 1, 0, 4, 3, 2], [7, 6, 5, 9, 8, 2, 1, 0, 4, 3], [8, 7, 6, 5, 9, 3, 2, 1, 0, 4],
     [9, 8, 7, 6, 5, 4, 3, 2, 1, 0]]
P = [[0, 1, 2, 3, 4, 5, 6, 7, 8, 9], [1, 5, 7, 6, 2, 8, 3, 0, 9, 4], [5, 8, 0, 3, 7, 9, 6, 1, 4, 2],
     [8, 9, 1, 6, 0, 4, 3, 5, 2, 7], [9, 4, 5, 3, 1, 2, 6, 8, 7, 0], [4, 2, 8, 6, 5, 7, 3, 9, 0, 1],
     [2, 7, 9, 3, 8, 0, 6, 4, 1, 5], [7, 0, 4, 6, 9, 1, 3, 2, 5, 8]]
INV = [0, 4, 3, 2, 1, 5, 6, 7, 8, 9]


def verhoeff_check_digit(payload):
    c = 0
    for i, ch in enumerate(reversed(payload)):
        c = D[c][P[(i + 1) % 8][int(ch)]]
    return INV[c]


def verhoeff_valid(digits):
    c = 0
    for i, ch in enumerate(reversed(digits)):
        c = D[c][P[i % 8][int(ch)]]
    return c == 0


def luhn_check_digit(payload):
    total = 0
    for i, ch in enumerate(reversed(payload)):
        d = int(ch)
        if i % 2 == 0:
            d *= 2
            if d > 9:
                d -= 9
        total += d
    return (10 - total % 10) % 10


def luhn_valid(digits):
    total = 0
    for i, ch in enumerate(reversed(digits)):
        d = int(ch)
        if i % 2 == 1:
            d *= 2
            if d > 9:
                d -= 9
        total += d
    return total % 10 == 0


def group(digits, sizes, sep):
    out, i = [], 0
    for s in sizes:
        out.append(digits[i:i + s])
        i += s
    return sep.join(out)


# --- generators ---------------------------------------------------------------------------
def aadhaar(valid=True):
    while True:
        payload = str(random.randint(2, 9)) + "".join(random.choices(string.digits, k=10))
        check = verhoeff_check_digit(payload)
        if valid:
            digits = payload + str(check)
        else:
            digits = payload + str(random.choice([d for d in range(10) if d != check]))
            if verhoeff_valid(digits):
                continue
        sep = random.choice([" ", "-", ""])
        return group(digits, [4, 4, 4], sep)


def card(valid=True):
    prefix = random.choice(["4", "51", "52", "53", "60", "65"])
    length = 16
    payload = prefix + "".join(random.choices(string.digits, k=length - 1 - len(prefix)))
    check = luhn_check_digit(payload)
    if not valid:
        check = (check + random.randint(1, 9)) % 10
    digits = payload + str(check)
    sep = random.choice([" ", "-", ""])
    return group(digits, [4, 4, 4, 4], sep)


PAN_VALID_TYPES = "ABCFGHLJPT"
PAN_INVALID_TYPES = "DEIKMNOQRSUVWXYZ"


def pan(valid=True):
    letters = "".join(random.choices(string.ascii_uppercase, k=3))
    holder = random.choice(PAN_VALID_TYPES if valid else PAN_INVALID_TYPES)
    return letters + holder + random.choice(string.ascii_uppercase) + "".join(
        random.choices(string.digits, k=4)) + random.choice(string.ascii_uppercase)


FIRST = ["ravi", "priya", "arjun", "sneha", "kiran", "meera", "vikram", "ananya", "rahul", "divya", "suresh", "fatima"]
LAST = ["kumar", "sharma", "reddy", "iyer", "nair", "patel", "singh", "das", "rao", "khan"]
PSPS = ["okaxis", "oksbi", "okhdfcbank", "okicici", "ybl", "paytm", "ibl", "axl", "upi", "apl"]
DOMAINS = ["gmail.com", "yahoo.co.in", "outlook.com", "company.in", "example.org", "mail.co.in"]
BANKS = ["HDFC", "ICIC", "SBIN", "UTIB", "KKBK", "PUNB", "BARB", "CNRB", "YESB", "IDIB"]


def handle():
    f, l = random.choice(FIRST), random.choice(LAST)
    return random.choice([f + "." + l, f + l, f + str(random.randint(1, 99)), f + "_" + l])


def upi():
    return handle() + "@" + random.choice(PSPS)


def email():
    return handle() + "@" + random.choice(DOMAINS)


def ifsc():
    return random.choice(BANKS) + "0" + "".join(random.choices(string.digits + string.ascii_uppercase, k=6))


def phone():
    number = str(random.randint(6, 9)) + "".join(random.choices(string.digits, k=9))
    style = random.choice(["plain", "+91", "+91 spaced", "+91-", "0", "split"])
    if style == "plain":
        return number
    if style == "+91":
        return "+91" + number
    if style == "+91 spaced":
        return "+91 " + number[:5] + " " + number[5:]
    if style == "+91-":
        return "+91-" + number
    if style == "0":
        return "0" + number
    return number[:5] + " " + number[5:]


GENERATORS = {
    "AADHAAR": aadhaar,
    "PAN": pan,
    "CARD": card,
    "UPI": upi,
    "EMAIL": email,
    "IFSC": ifsc,
    "PHONE": phone,
}

TEMPLATES = {
    "AADHAAR": ["My Aadhaar number is {v}.", "Aadhaar: {v}", "Please update KYC with Aadhaar {v} today",
                "aadhaar no {v}, name Ravi"],
    "PAN": ["My PAN is {v}.", "PAN: {v}", "Link PAN {v} to my account", "pan card {v} for the ITR"],
    "CARD": ["Charge my card {v} please", "Card number: {v}", "The payment from {v} failed",
             "Use card {v} expiring 09/29"],
    "UPI": ["Send the refund to {v}", "My UPI ID is {v}", "Pay {v} for the order", "UPI: {v}"],
    "EMAIL": ["Email me at {v}", "My email is {v}.", "Send the invoice to {v}", "contact: {v}"],
    "IFSC": ["IFSC code {v}", "Branch IFSC: {v}", "Transfer to account with IFSC {v}", "use ifsc {v} for NEFT"],
    "PHONE": ["Call me on {v}", "My mobile number is {v}.", "Phone: {v}", "WhatsApp {v} for updates"],
}

NEGATIVES = [
    lambda: f"Tracking number {aadhaar(valid=False)} is delayed",
    lambda: f"Reference {aadhaar(valid=False)} was generated",
    lambda: f"The card {card(valid=False)} looks wrong",
    lambda: f"Transaction id {card(valid=False)}",
    lambda: f"Code {pan(valid=False)} is not a PAN",
    lambda: f"Order ORD{random.randint(10000, 99999)} was shipped",
    lambda: f"Invoice INV-2026-{random.randint(10000, 99999)} is due",
    lambda: f"Created at 2026-{random.randint(1, 12):02d}-{random.randint(1, 28):02d}T10:{random.randint(10, 59)}:00Z",
    lambda: f"Amount ₹{random.randint(1, 99)},{random.randint(10, 99)},{random.randint(100, 999)} credited",
    lambda: f"Pin code {random.randint(110001, 855999)}",
    lambda: f"Call our toll-free number 1800 {random.randint(100, 999)} {random.randint(1000, 9999)}",
    lambda: f"Version {random.randint(1, 9)}.{random.randint(0, 20)}.{random.randint(0, 99)} released",
    lambda: f"OTP is {random.randint(100000, 999999)}",
    lambda: f"Account balance is {random.randint(1000, 999999)} rupees",
    lambda: f"Meeting at {random.randint(1, 12)}:{random.randint(10, 59)} on {random.randint(1, 28)}/12/2026",
]

cases = []


def add(text, expected, kind):
    cases.append({"id": len(cases) + 1, "text": text, "expected": expected, "kind": kind})


# Single-type positives: 40 per type.
for t, gen in GENERATORS.items():
    for _ in range(40):
        v = gen()
        add(random.choice(TEMPLATES[t]).format(v=v), [{"type": t, "value": v}], "single")

# Mixed sentences with two or three types.
for _ in range(110):
    types = random.sample(list(GENERATORS), random.choice([2, 3]))
    parts, expected = [], []
    for t in types:
        v = GENERATORS[t]()
        parts.append(random.choice(TEMPLATES[t]).format(v=v).rstrip("."))
        expected.append({"type": t, "value": v})
    add("; ".join(parts) + ".", expected, "mixed")

# Negatives: look-alikes that must not be flagged.
for _ in range(110):
    add(random.choice(NEGATIVES)(), [], "negative")

# --- Bank accounts and addresses (added with v1.1) ---------------------------------------
# Appended after the original cases so cases 1-500 stay byte-for-byte the same. Uses its own
# random generator for the same reason.
rng = random.Random(20261214)


def account():
    digits = str(rng.randint(1, 9)) + "".join(rng.choices(string.digits, k=rng.randint(8, 17)))
    if rng.random() < 0.3 and len(digits) == 12:
        return group(digits, [4, 4, 4], " ")
    return digits


ACCOUNT_TEMPLATES = ["Please credit my account number {v}", "A/c No. {v}", "my savings a/c is {v}",
                     "Acct #: {v}", "account no: {v} at the branch", "Refund to account {v}",
                     "bank account number - {v}", "khata number {v} hai"]

HOUSES = ["Flat {n}", "H.No {n}-{m}-{k}", "House {n}", "Plot {n}", "Door No. {n}-{m}", "Shop No {n}", "{n}", "B-{n}"]
STREETS = ["MG Road", "Station Road", "2nd Cross", "Gandhi Nagar", "Sector {n}", "Road No {n}", "Nehru Colony",
           "4th Main Road", "Sai Residency", "Green Park Apartments", "Near Clock Tower"]
AREAS = ["Madhapur", "Jubilee Hills", "Indiranagar", "Andheri East", "Salt Lake", "Kothrud", "Anna Nagar", "Gomti Nagar"]
CITIES = [("Hyderabad", "500"), ("Bengaluru", "560"), ("Mumbai", "400"), ("Kolkata", "700"), ("Pune", "411"),
          ("Chennai", "600"), ("Lucknow", "226"), ("Noida", "201")]


def address():
    n, m, k = rng.randint(1, 450), rng.randint(1, 9), rng.randint(10, 99)
    city, prefix = rng.choice(CITIES)
    pin = prefix + "".join(rng.choices(string.digits, k=3))
    parts = [rng.choice(HOUSES).format(n=n, m=m, k=k), rng.choice(STREETS).format(n=rng.randint(1, 60))]
    if not any(w in parts[1] for w in ["Road", "Cross", "Nagar", "Sector", "Colony", "Residency", "Apartments", "Near"]):
        parts[1] += " Road"
    parts.append(rng.choice(AREAS))
    sep = rng.choice([" ", " - "])
    return ", ".join(parts) + ", " + city + sep + pin


ADDRESS_TEMPLATES = ["Deliver to {v}.", "My address is {v}", "Address: {v}", "Ship it to {v} please",
                     "Send the documents to {v}"]

ACCOUNT_NEGATIVES = [
    lambda: f"Account balance is {rng.randint(1000, 999999)} rupees",
    # Starts with 1-4: a 10-digit number starting with 6-9 is a valid phone number shape.
    lambda: f"Accounting code {rng.randint(10**9, 5 * 10**9 - 1)} for Q{rng.randint(1, 4)}",
    lambda: f"account {rng.randint(1000, 99999)} was closed",
    lambda: f"Your account was created on {rng.randint(1, 28)}/{rng.randint(1, 12)}/2025",
    lambda: f"Ticket {rng.randint(10**10, 10**11 - 1)} is open",
]
ADDRESS_NEGATIVES = [
    lambda: f"Order {rng.randint(110001, 855999)} shipped from the warehouse near the main road",
    lambda: f"Road tax paid: {rng.randint(110001, 855999)}",
    lambda: f"Flat rate of {rng.randint(5, 28)}%, code {rng.randint(110001, 855999)}",
    lambda: f"Revenue near the target, grew to {rng.randint(110001, 855999)} units",
    lambda: f"Phase {rng.randint(1, 5)} results: {rng.randint(110001, 855999)} records processed",
]

for _ in range(40):
    v = account()
    add(rng.choice(ACCOUNT_TEMPLATES).format(v=v), [{"type": "ACCOUNT", "value": v}], "single")
for _ in range(40):
    v = address()
    add(rng.choice(ADDRESS_TEMPLATES).format(v=v), [{"type": "ADDRESS", "value": v}], "single")
for _ in range(20):
    a, d = account(), address()
    add(f"Refund to a/c {a}, and courier the card to {d}",
        [{"type": "ACCOUNT", "value": a}, {"type": "ADDRESS", "value": d}], "mixed")
for _ in range(40):
    add(rng.choice(ACCOUNT_NEGATIVES + ADDRESS_NEGATIVES)(), [], "negative")

# --- Values next to other numbers, and more label styles (added 2026-12-31) ----------------
# Its own random generator again, so cases 1-640 stay byte-for-byte the same.
random.seed(20261231)
rng = random.Random(20261231)


def date():
    d, m, y = rng.randint(1, 28), rng.randint(1, 12), rng.randint(1960, 2005)
    return rng.choice([f"{d:02d}-{m:02d}-{y}", f"{d:02d}/{m:02d}/{y}", f"{y}-{m:02d}-{d:02d}"])


def mobile():
    return str(rng.randint(6, 9)) + "".join(rng.choices(string.digits, k=9))


def compact_account():
    return str(rng.randint(1, 9)) + "".join(rng.choices(string.digits, k=rng.randint(10, 15)))


def labelled_address():
    head, pin = address().rsplit(" ", 1)
    return head.removesuffix(" -") + rng.choice([", PIN: ", " PIN: ", ", Pin code ", ", pincode: "]) + pin


for _ in range(15):
    v = card()
    tail = rng.choice([f"{rng.randint(1, 12):02d}/{rng.randint(27, 32)}", str(rng.randint(100, 999)),
                       f"{rng.randint(1, 12):02d}/{rng.randint(27, 32)} {rng.randint(100, 999)}"])
    add(f"card {v} {tail}", [{"type": "CARD", "value": v}], "adjacent")
for _ in range(15):
    v, p = aadhaar(), mobile()
    if rng.random() < 0.5:
        add(f"Aadhaar {v} {p}", [{"type": "AADHAAR", "value": v}, {"type": "PHONE", "value": p}], "adjacent")
    else:
        add(rng.choice(["Aadhaar {v} {d}", "DOB {d} {v}"]).format(v=v, d=date()), [{"type": "AADHAAR", "value": v}], "adjacent")
for _ in range(10):
    v, p = compact_account(), mobile()
    add(f"a/c {v} {p}", [{"type": "ACCOUNT", "value": v}, {"type": "PHONE", "value": p}], "adjacent")
for _ in range(15):
    v = compact_account()
    label = rng.choice(["Acc. No. {v}", "Acct. No. {v}", "A/c. No.: {v}", '"account_number": "{v}"', '"accountNumber": "{v}"'])
    add(label.format(v=v), [{"type": "ACCOUNT", "value": v}], "single")
for _ in range(5):
    v = upi()
    add(f"UPI ID:-{v}", [{"type": "UPI", "value": v}], "single")
for _ in range(15):
    v = labelled_address()
    add(f"Deliver to {v}", [{"type": "ADDRESS", "value": v}], "single")
for _ in range(10):
    add(rng.choice([
        lambda: f"Ref {card(valid=False)} {rng.randint(1, 12):02d}/{rng.randint(27, 32)}",
        lambda: f"Reset the building access PIN: {rng.randint(110001, 855999)}",
        lambda: f"account_id: {rng.randint(10**11, 5 * 10**11)}, status active",
    ])(), [], "negative")

with OUT.open("w", encoding="utf-8") as f:
    for c in cases:
        f.write(json.dumps(c, ensure_ascii=False) + "\n")

print(len(cases), dict(Counter(c["kind"] for c in cases)))
