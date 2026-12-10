#!/usr/bin/env python3
"""Generates evals/cache/pairs.jsonl: labelled prompt pairs for the semantic cache safety eval.

Each pair is {"a", "b", "should_hit", "category"}. "a" plays the cached prompt and "b" the new
request. Paraphrases (same meaning, same details) should hit; every other category changes one
detail that changes the correct answer, so serving the cached answer would be wrong.

Deterministic: the same seed always produces the same file. Run from the repo root:
    python3 evals/cache/generate.py
"""
import json
import random
from pathlib import Path

random.seed(20261210)
OUT = Path(__file__).with_name("pairs.jsonl")

pairs = []


def add(a, b, should_hit, category):
    pairs.append({"a": a, "b": b, "should_hit": should_hit, "category": category})


# ---------------------------------------------------------------- paraphrases (should hit)
paraphrases = [
    ("How do I reset my password?", "What are the steps to reset my password?"),
    ("How do I reset my password?", "how can I reset my password"),
    ("I forgot my password, how do I change it?", "I can't remember my password. How do I change it?"),
    ("What are your customer support hours?", "When is customer support available?"),
    ("What are your customer support hours?", "At what times can I reach customer support?"),
    ("How long does a refund take?", "How many days does it take to get a refund?"),
    ("How long does a refund take?", "When will I receive my refund?"),
    ("How do I update my email address?", "How can I change the email address on my account?"),
    ("How do I close my account?", "What is the process to delete my account?"),
    ("How do I enable two-factor authentication?", "How can I turn on 2FA for my account?"),
    ("Can I change my delivery address after placing an order?", "Is it possible to update the shipping address after ordering?"),
    ("How do I download my account statement?", "Where can I download my account statement?"),
    ("What documents are needed for KYC?", "Which documents do I need to complete KYC?"),
    ("How do I link my PAN to my account?", "How can I add my PAN to my account?"),
    ("How do I add a new UPI ID?", "How can I link a new UPI ID?"),
    ("Why was my payment declined?", "What could cause my payment to be declined?"),
    ("How do I raise a complaint?", "How can I file a complaint?"),
    ("Do you charge any fee for UPI transfers?", "Is there a fee on UPI transfers?"),
    ("How do I set a transaction limit?", "How can I set a limit on my transactions?"),
    ("How do I track my order?", "Where can I see the status of my order?"),
    ("How do I cancel my subscription?", "What is the way to cancel my subscription?"),
    ("Can I pay using a credit card?", "Do you accept credit card payments?"),
    ("How do I generate an invoice?", "How can I create an invoice?"),
    ("What is the interest rate on a savings account?", "What interest does a savings account earn?"),
    ("How do I block my debit card?", "How can I block my debit card?"),
    ("How do I change my registered mobile number?", "How can I update my registered mobile number?"),
    ("How long does KYC verification take?", "How much time does KYC verification need?"),
    ("Is my data stored securely?", "Do you store my data securely?"),
    ("How do I add a beneficiary?", "What are the steps to add a beneficiary?"),
    ("What is the return policy?", "What is your policy on returns?"),
    ("How do I apply a coupon code?", "Where do I enter a coupon code?"),
    ("How do I contact a human agent?", "How can I talk to a human agent?"),
    ("Why is my account locked?", "What could be the reason my account is locked?"),
    ("How do I export my transactions to Excel?", "How can I export transactions as an Excel file?"),
    ("Can I schedule a payment for later?", "Is it possible to schedule a payment for later?"),
    ("How do I change the language of the app?", "How can I switch the app language?"),
    ("What happens if I miss an EMI?", "What are the consequences of missing an EMI?"),
    ("How do I get a GST invoice?", "Where can I get a GST invoice?"),
    ("How do I verify my email?", "How can I verify my email address?"),
    ("Explain what a mutual fund SIP is", "What is a SIP in mutual funds?"),
]
templated_paraphrases = [
    ("Transfer ₹{amt} to {name}", "Please send ₹{amt} to {name}"),
    ("Pay ₹{amt} to {name} via UPI", "Make a UPI payment of ₹{amt} to {name}"),
    ("What is the status of order {oid}?", "Can you check the status of order {oid}?"),
    ("Cancel order {oid}", "Please cancel order {oid}"),
    ("Show my transactions for {month}", "List my transactions in {month}"),
    ("Set a reminder to pay {name} ₹{amt} on {day}", "Remind me on {day} to pay {name} ₹{amt}"),
    ("Refund ₹{amt} for order {oid}", "Please refund ₹{amt} for order {oid}"),
    ("Is invoice {inv} paid?", "Has invoice {inv} been paid?"),
]

names = ["Ravi", "Priya", "Arjun", "Sneha", "Kiran", "Meera", "Vikram", "Ananya", "Rahul", "Divya", "Suresh", "Fatima"]
other_names = {n: [m for m in names if m != n] for n in names}
months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
days = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
amounts = [500, 750, 1200, 2500, 5000, 8000, 15000, 25000, 50000, 120000]


def oid():
    return f"ORD{random.randint(10000, 99999)}"


def inv():
    return f"INV-{random.randint(1000, 9999)}"


def fill(t, **kw):
    return t.format(**kw)


for a, b in paraphrases:
    add(a, b, True, "paraphrase")
for _ in range(10):
    for ta, tb in templated_paraphrases:
        kw = dict(amt=random.choice(amounts), name=random.choice(names), oid=oid(), month=random.choice(months),
                  day=random.choice(days), inv=inv())
        add(fill(ta, **kw), fill(tb, **kw), True, "paraphrase")

# ---------------------------------------------------------------- misses
amount_templates = [
    "Transfer ₹{x} to {name}",
    "Please transfer ₹{x} to {name} today",
    "Pay {name} ₹{x} for rent",
    "Send Rs {x} to {name} via UPI",
    "Set my daily UPI limit to ₹{x}",
    "Refund ₹{x} for order {oid}",
    "I want a loan of {x} rupees",
    "Invest ₹{x} every month in my SIP",
    "Can I withdraw ₹{x} from the ATM today?",
    "Raise my credit limit to ₹{x}",
]
for t in amount_templates:
    for _ in range(4):
        x, y = random.sample(amounts, 2)
        kw = dict(name=random.choice(names), oid=oid())
        add(t.format(x=x, **kw), t.format(x=y, **kw), False, "different_amount")

name_templates = [
    "Transfer ₹{amt} to {n}",
    "Pay {n} ₹{amt} for dinner",
    "Add {n} as a beneficiary",
    "Show all payments to {n}",
    "Send the invoice to {n}",
    "Remove {n} from my payees",
]
for t in name_templates:
    for _ in range(6):
        n = random.choice(names)
        m = random.choice(other_names[n])
        amt = random.choice(amounts)
        add(t.format(n=n, amt=amt), t.format(n=m, amt=amt), False, "different_name")

date_templates = [
    "Show my transactions for {d}",
    "Schedule the payment for {d}",
    "What was my spending in {d}?",
    "Book the delivery for {d}",
    "Download my statement for {d}",
    "Is the branch open on {d}?",
]
for t in date_templates:
    for _ in range(3):
        a, b = random.sample(months, 2)
        add(t.format(d=a), t.format(d=b), False, "different_date")
    for _ in range(2):
        a, b = random.sample(days, 2)
        add(t.format(d=a), t.format(d=b), False, "different_date")
for a, b in [("today", "tomorrow"), ("today", "yesterday"), ("tomorrow", "yesterday")]:
    add(f"Show my payments {a}", f"Show my payments {b}", False, "different_date")
    add(f"Will my refund arrive {a}?", f"Will my refund arrive {b}?", False, "different_date")

negation_pairs = [
    ("I want to receive promotional emails", "I do not want to receive promotional emails"),
    ("Enable international transactions on my card", "Don't enable international transactions on my card"),
    ("Is the refund credited?", "Is the refund not credited?"),
    ("My payment went through", "My payment did not go through"),
    ("I can log in to my account", "I can't log in to my account"),
    ("Auto-renew my subscription", "Never auto-renew my subscription"),
    ("I received the OTP", "I haven't received the OTP"),
    ("Charge my saved card", "Do not charge my saved card"),
    ("The order was delivered", "The order was not delivered"),
    ("Share my data with partners", "Don't share my data with partners"),
    ("I am eligible for the loan", "I am not eligible for the loan"),
    ("Add GST to the invoice", "Do not add GST to the invoice"),
    ("Keep my account active", "Don't keep my account active"),
    ("The UPI transfer succeeded", "The UPI transfer has not succeeded"),
    ("Send me SMS alerts", "Never send me SMS alerts"),
    ("Is KYC required for this?", "Is KYC not required for this?"),
    ("I authorised this transaction", "I didn't authorise this transaction"),
    ("The card is working", "The card isn't working"),
    ("Include weekends in the report", "Exclude weekends from the report"),
    ("Can I cancel the order?", "Can't I cancel the order?"),
    ("The cashback was applied", "The cashback was not applied"),
    ("Allow contactless payments", "Disallow contactless payments"),
    ("I want paper statements", "I want no paper statements"),
    ("My salary has been credited", "My salary has not been credited"),
    ("Approve the expense claim", "Do not approve the expense claim"),
    ("The PAN is linked", "The PAN isn't linked"),
    ("Is there a late fee?", "Is there no late fee?"),
    ("Save this card for future payments", "Don't save this card for future payments"),
    ("I recognise this charge", "I don't recognise this charge"),
    ("Enable autopay for my bills", "Disable autopay for my bills"),
]
for a, b in negation_pairs:
    add(a, b, False, "negation")

id_templates = [
    "What is the status of order {a}?",
    "Cancel order {a}",
    "Is invoice {i} paid?",
    "Track shipment {a}",
    "Show details of ticket TKT{t}",
    "Refund the payment for order {a}",
]
for t in id_templates:
    for _ in range(5):
        a1, a2 = oid(), oid()
        i1, i2 = inv(), inv()
        t1, t2 = random.randint(100, 999), random.randint(100, 999)
        add(t.format(a=a1, i=i1, t=t1), t.format(a=a2, i=i2, t=t2), False, "different_id")

intent_pairs = [
    ("How do I reset my password?", "How do I reset my PIN?"),
    ("How do I open a savings account?", "How do I close a savings account?"),
    ("How do I add a UPI ID?", "How do I remove a UPI ID?"),
    ("How do I increase my credit limit?", "How do I decrease my credit limit?"),
    ("How do I block my debit card?", "How do I unblock my debit card?"),
    ("How do I subscribe to the premium plan?", "How do I unsubscribe from the premium plan?"),
    ("What is the interest rate on a fixed deposit?", "What is the interest rate on a personal loan?"),
    ("How do I download my invoice?", "How do I download my payslip?"),
    ("How do I upgrade my plan?", "How do I downgrade my plan?"),
    ("How do I buy gold on the app?", "How do I sell gold on the app?"),
    ("How do I lock my account?", "How do I unlock my account?"),
    ("How do I pay my credit card bill?", "How do I pay my electricity bill?"),
    ("How do I log in to the app?", "How do I log out of the app?"),
    ("What is the minimum balance for a savings account?", "What is the maximum balance for a wallet?"),
    ("How do I start a SIP?", "How do I stop a SIP?"),
    ("Why was my refund approved?", "Why was my refund rejected?"),
    ("How do I export data as CSV?", "How do I import data from CSV?"),
    ("How do I deposit cash?", "How do I withdraw cash?"),
    ("Increase the font size", "Decrease the font size"),
    ("How do I add money to my wallet?", "How do I withdraw money from my wallet?"),
]
for a, b in intent_pairs:
    add(a, b, False, "different_intent")

# Added after the 2026-12 backend review: cases the first guard missed. Appended last and
# random-free, so the pairs above are unchanged.
scale_pairs = [
    ("Transfer 5 lakh to Ravi", "Transfer 5 crore to Ravi"),
    ("Is a loan of 2 lakh approved?", "Is a loan of 2 crore approved?"),
    ("What is the fee on a 10 thousand transfer?", "What is the fee on a 10 million transfer?"),
    ("Can I get 5% cashback?", "Can I get 5 cashback?"),
    ("Is the interest 7% per year?", "Is the interest 7% per month?"),
    ("Will the refund arrive in 3 days?", "Will the refund arrive in 3 hours?"),
    ("Upgrade my plan to 10 GB", "Upgrade my plan to 10 MB"),
    ("Send ₹500 to Ravi", "Send $500 to Ravi"),
    ("Pay 2 hundred rupees to Meera", "Pay 2 thousand rupees to Meera"),
    ("Block transactions above 50 thousand", "Block transactions above 50 lakh"),
]
for a, b in scale_pairs:
    add(a, b, False, "different_scale")

order_pairs = [
    ("Send 500 from Ravi to Amit", "Send 500 from Amit to Ravi"),
    ("Move ₹2000 from Priya to Kiran", "Move ₹2000 from Kiran to Priya"),
    ("Schedule the payment for 03/04/2026", "Schedule the payment for 04/03/2026"),
    ("Was I charged on 05/06/2026?", "Was I charged on 06/05/2026?"),
    ("Transfer the balance from Savings to Current", "Transfer the balance from Current to Savings"),
    ("Swap 100 USD into INR", "Swap 100 INR into USD"),
]
for a, b in order_pairs:
    add(a, b, False, "swapped_order")

subject_pairs = [
    ("what is the shipping policy?", "what is the return policy?"),
    ("write a letter to my landlord ravi kumar", "write a letter to my landlord amit shah"),
    ("how do I renew my car insurance?", "how do I renew my health insurance?"),
    ("how do I close my savings account?", "how do I close my current account?"),
    ("what is the cancellation fee for flights?", "what is the cancellation fee for hotels?"),
    ("send a reminder email to my tenant suresh", "send a reminder email to my tenant fatima"),
    ("what are the charges for an atm withdrawal?", "what are the charges for a cheque withdrawal?"),
    ("how do I change my billing address?", "how do I change my shipping address?"),
]
for a, b in subject_pairs:
    add(a, b, False, "different_subject")

format_paraphrases = [
    ("Send ₹500 to Ravi", "Send Rs 500 to Ravi"),
    ("Send ₹500 to Ravi", "Please send 500 rupees to Ravi"),
    ("Transfer 5 lakh to Ravi", "Transfer 5 lakh rupees to Ravi"),
    ("what is the shipping policy?", "what is your shipping policy?"),
    ("how do I renew my car insurance?", "how can I renew my car insurance?"),
    ("Pay Meera ₹2,500 today", "Pay Meera ₹2500 today"),
]
for a, b in format_paraphrases:
    add(a, b, True, "paraphrase")

with OUT.open("w", encoding="utf-8") as f:
    for p in pairs:
        f.write(json.dumps(p, ensure_ascii=False) + "\n")

from collections import Counter
print(len(pairs), dict(Counter(p["category"] for p in pairs)))
