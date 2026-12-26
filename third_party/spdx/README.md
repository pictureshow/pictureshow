# License texts

The standard texts of licenses that libraries name in their POM without including the text, from the SPDX license list
(`https://spdx.org/licenses/<id>.txt`). The license catalog takes them from here. The AboutLibraries plugin loads them from that address on
every build, also with `fetchRemoteLicense = false`, and leaves the text out without an error when nothing answers.
