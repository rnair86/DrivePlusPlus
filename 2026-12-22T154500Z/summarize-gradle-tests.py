import xml.etree.ElementTree as ET
roots = [
 r'user-service/build/test-results/test',
 r'course-service/build/test-results/test',
 r'appointment-service/build/test-results/test',
 r'notification-service/build/test-results/test',
]
total_t = total_f = total_e = total_s = 0
for root in roots:
    for name in __import__('os').listdir(root):
        if name.endswith('.xml'):
            t = ET.parse(__import__('os').path.join(root, name)).getroot()
            total_t += int(t.attrib.get('tests', 0)); total_f += int(t.attrib.get('failures', 0)); total_e += int(t.attrib.get('errors', 0)); total_s += int(t.attrib.get('skipped', 0))
print(f'gradle test results: tests={total_t} failures={total_f} errors={total_e} skipped={total_s}')
t = ET.parse('user-service/build/test-results/test/TEST-org.rnair.driveplusplus.userservice.web.api.StudentResourceTest.xml').getroot()
names = [c.attrib['name'] for c in t.findall('testcase')]
print('StudentResourceTest tests=', t.attrib['tests'], 'failures=', t.attrib['failures'], 'errors=', t.attrib['errors'])
print('has no-query admin search test:', 'adminSearchesStudentsWithNoQueryParametersUsingDefaultPageAndSize()' in names)
