#include "discord_overlay.hpp"

#include <cassert>

using namespace switchu::daemon::discordoverlay;

int main()
{
    Request r;
    assert(parseRequest("7\nlist\n\n", r) && r.id == "7" && r.op == "list");
    assert(parseRequest("8\nread\n123456789012345678\n", r) && r.channel == "123456789012345678");
    assert(parseRequest("9\nsend\n42\nhello there\n", r) && r.text == "hello there");
    assert(parseRequest("9\nsend\n42\ntwo\nlines", r) && r.text == "two\nlines");
    assert(!parseRequest("9\nsend\n42\n", r));                  // nothing to send
    assert(!parseRequest("9\nread\n../../etc\n", r));           // not an id
    assert(!parseRequest("9\nread\n12?x=1\n", r));
    assert(!parseRequest("9\ndelete\n42\n", r));
    assert(!parseRequest("9\nlist", r));                        // cut short

    const std::string lists = R"({"account":"100","dms":[{"id":"5","name":"Alex\tB"},{"id":"bad","name":"x"},{"id":"6","name":""}],"servers":[]})";
    assert(listLines(lists) == "c\t5\tAlex B\nc\t6\tChat\n");
    assert(myId(lists) == "100");
    assert(listLines("not json").empty());

    std::string out;
    const std::string body = R"([
        {"author":{"id":"100","username":"me","global_name":null},"content":"newest\nline"},
        {"author":{"id":"200","username":"sam","global_name":"Sam"},"content":"","attachments":[{"id":"1"}]},
        {"author":{"id":"200","username":"sam"},"content":""},
        {"author":{"id":"200","username":"sam","global_name":"Sam"},"content":"oldest"}])";
    assert(messageLines(body, "100", out));
    assert(out == "m\t0\tSam\toldest\nm\t0\tSam\t[a picture or a file]\nm\t1\tme\tnewest line\n");
    assert(!messageLines(R"({"message":"401: Unauthorized"})", "100", out));

    assert(sendBody("hi \"you\"") == R"({"content":"hi \"you\""})");
    assert(sendBody(std::string("bad \xFF")).find("content") != std::string::npos); // (not thrown)
    assert(answer("3", "ok", "c\t1\tA\n") == "3\nok\nc\t1\tA\n");
    return 0;
}
