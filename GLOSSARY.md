# Drive Plus Plus

The language of a driving school's day-to-day work: its people, teaching, tests and money.

## People

**Office staff**:
A person who runs the school's records, schedule and billing. The account role is `ADMIN`.
_Avoid_: Admin user, operator

**Student**:
A person learning to drive with the school.
_Avoid_: Learner (that is a license stage), customer, client

**Instructor**:
A person who teaches students.
_Avoid_: Teacher, trainer

**License stage**:
Where a student is on the way to a full licence: learner, provisional or full.

**Account status**:
Whether a person can sign in: active, suspended or archived.

**Guardian contact**:
How to reach the adult responsible for a student under 18.

## Teaching

**Course**:
Something the school teaches, with a price: theory, practical or both.
_Avoid_: Class, program

**Batch**:
One scheduled run of a course, with an instructor, dates and a limited number of seats.
_Avoid_: Class, cohort, intake

**Session**:
One meeting of a batch at a date and time.
_Avoid_: Class, lesson

**Enrolment**:
A student's place in a batch. Code and API paths spell it "enrollment".
_Avoid_: Registration (that is creating the person), booking

**Appointment**:
A one-to-one time between a student and an instructor.
_Avoid_: Lesson, booking, session

**Availability**:
The weekly hours in which an instructor can take appointments.
_Avoid_: Slot (a slot is a specific free time)

## Tests and money

**Test**:
A mock or official theory or road assessment of one student.
_Avoid_: Exam

**Invoice**:
An amount a student owes, with a due date.
_Avoid_: Bill

**Payment**:
Money received against an invoice. An invoice may take several.
_Avoid_: Transaction, receipt
