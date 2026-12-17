Question
Create an HTTP GET method to fetch information from the articles and article_users databases. The data may span multiple pages, accessible by appending &page=num, where num is the page number.
 
Function Description
Given a string of author, getAuthorHistory must perform the following tasks:
Initialize the history array to store a list of string elements. 
Query https://jsonmock.hackerrank.com/api/article_users?username=<authorName>(replace <authorName>) to retrieve author information in the  data field.
Store the value of the about field from the query response.  If the about field is empty or null, do not store a value for this item.
Query https://jsonmock.hackerrank.com/api/articles?author=<authorName>(replace <authorName>), to retrieve the list of author's articles in the data field.
Add the title from each record returned in the data field to the history array. 
If the title field is null or empty then use the story_title to add in the history array.
If the title and story_title fields are null or empty then ignore the record to add in the history array.
Based on the total_pagescount, fetch all the data (pagination), and repeat steps 4 and 5.
Return the history array.
 
The query response from the website is a JSON response with the following five fields:
page: the current page
per_page: the maximum number of results per page
total: the total number of records in the search result
total_pages: the total number of pages which must be queried to get all the results
data: an array of JSON objects that contain article information

Submission Requirements
Git repository: An accessible link to your source code, including a README with local setup instructions, AI tools used and any known limitations.
Ensure both links are accessible to the interview panel and that your submission does not expose credentials or sensitive information.

Mock API for this so no sensitive credentials but it will be configurable where needed

Guidelines

Tools
Java 21, maven, local setup with docker. run all unit tests locally

Performance
Try to optimize on the number of calls to reduce latency

General
All parameters like calls in parallel (to limit external calls) should be configurable, use profiles for local. Later variables will be replaced, so use templates.
Final deployment will be in cloud container environment using helm chart, out of scope for this exercise but keep development in that direction

Test Cases
Cover all negative cases, null field tests, request validations, security considerations, no assumptions. Also, API should not leak any information to consdier global handler as well handling specific cases.

Security
Implement basic api key based security for now, which can be exposed as env variables. Later it will be changed.

